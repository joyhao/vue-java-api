package com.joykit.modular.upload.service;

import com.joykit.common.exception.BusinessException;
import com.joykit.modular.upload.dto.UploadCreate;
import com.joykit.modular.upload.repository.UploadStore;
import com.joykit.modular.upload.repository.UploadStore.Part;
import com.joykit.modular.upload.repository.UploadStore.Session;
import com.joykit.modular.upload.vo.UploadView;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Service
public class UploadService {
    public static final int CHUNK_SIZE = 4 * 1024 * 1024;
    public static final long MAX_SIZE = 20L * 1024 * 1024 * 1024;
    private static final long TTL_SECONDS = 7 * 24 * 60 * 60;
    private static final int MAX_ACTIVE = 10;
    private static final int PAGE_SIZE = 50;
    private static final HexFormat HEX = HexFormat.of();
    private final UploadStore store;
    private final TransactionTemplate transaction;
    private final Path root;
    private final Path mediaRoot;
    private final long maxUserBytes;
    private final ExecutorService cleanupExecutor;
    private final AtomicBoolean cleanupRunning = new AtomicBoolean();

    public UploadService(UploadStore store, TransactionTemplate transaction,
                         @Qualifier("uploadCleanupExecutor") ExecutorService cleanupExecutor,
                         @Value("${app.upload.root:./data/uploads}") String root,
                         @Value("${app.video.root}") String videoRoot,
                         @Value("${app.upload.max-user-bytes:107374182400}") long maxUserBytes) {
        this.store = store;
        this.transaction = transaction;
        this.cleanupExecutor = cleanupExecutor;
        this.root = Path.of(root).toAbsolutePath().normalize();
        this.mediaRoot = Path.of(videoRoot).toAbsolutePath().normalize().resolve("uploads");
        this.maxUserBytes = maxUserBytes;
    }

    @Transactional
    public UploadView create(long owner, UploadCreate input) {
        if (input.size() > MAX_SIZE) throw invalid("文件大小不能超过 20 GiB");
        String name = safeName(input.name());
        store.lockOwner(owner);
        store.expireOwner(owner);
        var existing = store.active(owner, input.fingerprint(), input.size());
        if (existing.isPresent()) return view(existing.get());
        if (store.activeCount(owner) >= MAX_ACTIVE) throw conflict("未完成的上传任务过多，请先取消或完成已有任务");
        long reserved = store.reservedBytes(owner);
        if (reserved > maxUserBytes || input.size() > maxUserBytes - reserved) throw conflict("文件容量已超过账号配额");
        UUID id = UUID.randomUUID();
        int count = (int) ((input.size() + CHUNK_SIZE - 1) / CHUNK_SIZE);
        store.insert(id, owner, name, input.size(), input.fingerprint(), CHUNK_SIZE, count, TTL_SECONDS);
        return view(require(id, owner, false));
    }

    public List<UploadView> list(long owner, int page) {
        if (page < 1 || page > 100000) throw invalid("页码无效");
        return store.list(owner, (page - 1) * PAGE_SIZE, PAGE_SIZE).stream().map(this::view).toList();
    }

    public UploadView get(long owner, UUID id) {
        return view(require(id, owner, false));
    }

    /** Stream to a temporary file first. Only the short registration step holds the session lock. */
    public void putPart(long owner, UUID id, int index, String hash, InputStream input) {
        if (hash == null || !hash.matches("[a-f0-9]{64}")) throw invalid("分片校验值无效");
        Session initial = require(id, owner, false);
        live(initial);
        int expected = expectedSize(initial, index);
        Path temp = null;
        try {
            Files.createDirectories(root.resolve("staging"));
            temp = Files.createTempFile(root.resolve("staging"), "part-", ".tmp");
            MessageDigest digest = sha256();
            int length = 0;
            try (OutputStream out = Files.newOutputStream(temp)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    if (read > expected - length) throw invalid("分片长度超过预期");
                    out.write(buffer, 0, read);
                    digest.update(buffer, 0, read);
                    length += read;
                }
            }
            if (length != expected || !HEX.formatHex(digest.digest()).equals(hash)) {
                throw invalid("分片长度或校验值不匹配");
            }
            Path staged = temp;
            transaction.executeWithoutResult(status -> {
                Session locked = require(id, owner, true);
                live(locked);
                var previous = store.part(id, index);
                if (previous.isPresent() && !previous.get().sha256().equals(hash)) {
                    throw conflict("该分片已存在且内容不同");
                }
                if (previous.isPresent() && Files.isRegularFile(partPath(id, index))) return;
                try {
                    Files.createDirectories(partsDir(id));
                    move(staged, partPath(id, index));
                } catch (IOException exception) {
                    throw new UncheckedIOException(exception);
                }
                store.savePart(id, index, expected, hash, TTL_SECONDS);
            });
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        } finally {
            if (temp != null) {
                try { Files.deleteIfExists(temp); }
                catch (IOException exception) { log.warn("Cannot remove upload staging file", exception); }
            }
        }
    }

    /** The session lock also prevents cancellation and part replacement during assembly. */
    public UploadView complete(long owner, UUID id) {
        UploadView result = transaction.execute(status -> {
            Session session = require(id, owner, true);
            if ("COMPLETED".equals(session.status())) return view(session);
            live(session);
            List<Part> parts = store.parts(id);
            if (parts.size() != session.chunkCount()) throw conflict("分片尚未上传完整");
            Path assembled = null;
            try {
                Files.createDirectories(partsDir(id));
                Files.createDirectories(mediaDir(id));
                assembled = Files.createTempFile(mediaDir(id), ".assembling-", ".tmp");
                MessageDigest tree = sha256();
                try (OutputStream out = Files.newOutputStream(assembled)) {
                    byte[] buffer = new byte[64 * 1024];
                    for (int i = 0; i < parts.size(); i++) {
                        Part part = parts.get(i);
                        if (part.index() != i || part.size() != expectedSize(session, i)) {
                            throw conflict("分片记录不完整");
                        }
                        MessageDigest digest = sha256();
                        long size = 0;
                        try (InputStream in = Files.newInputStream(partPath(id, i))) {
                            int read;
                            while ((read = in.read(buffer)) != -1) {
                                out.write(buffer, 0, read);
                                digest.update(buffer, 0, read);
                                size += read;
                            }
                        }
                        byte[] hash = digest.digest();
                        if (size != part.size() || !HEX.formatHex(hash).equals(part.sha256())) {
                            throw conflict("服务器分片校验失败，请取消后重新上传");
                        }
                        tree.update(hash);
                    }
                }
                if (!HEX.formatHex(tree.digest()).equals(session.fingerprint())) {
                    throw conflict("文件校验失败，请取消后重新上传");
                }
                move(assembled, filePath(session));
                store.finish(id, "COMPLETED");
                return view(require(id, owner, false));
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            } finally {
                try { if (assembled != null) Files.deleteIfExists(assembled); }
                catch (IOException exception) { log.warn("Cannot remove assembly temporary file", exception); }
            }
        });
        return result;
    }

    public void delete(long owner, UUID id) {
        // Commit the state change before the scheduled cleanup touches disk.
        transaction.executeWithoutResult(tx -> {
            Session session = require(id, owner, true);
            if ("CANCELED".equals(session.status()) || "EXPIRED".equals(session.status())) return;
            store.finish(id, "CANCELED");
        });
    }

    public Path download(long owner, UUID id) {
        Session session = require(id, owner, false);
        if (!"COMPLETED".equals(session.status())) throw conflict("文件尚未完成");
        Path path = filePath(session);
        if (!Files.isRegularFile(path)) throw conflict("文件暂时不可用");
        return path;
    }

    public List<UploadStore.CleanupFailure> cleanupFailures(long owner) {
        return store.cleanupFailures(owner);
    }

    public void retryCleanup(long owner, UUID id) {
        if (!store.retryCleanup(owner, id)) throw conflict("该清理任务当前不可重试");
    }

    @Scheduled(fixedDelayString = "${app.upload.cleanup-interval-ms:60000}", initialDelay = 60000)
    public void cleanup() {
        if (!cleanupRunning.compareAndSet(false, true)) return;
        try {
            cleanupExecutor.execute(() -> {
                try { cleanupBatch(); }
                catch (RuntimeException exception) { log.warn("Upload cleanup cycle failed", exception); }
                finally { cleanupRunning.set(false); }
            });
        } catch (RejectedExecutionException exception) {
            cleanupRunning.set(false);
            log.warn("Upload cleanup executor unavailable", exception);
        }
    }

    private void cleanupBatch() {
        store.expire();
        store.releaseExpiredCleanupLeases();
        // Bound disk work per cycle and per instance.
        for (int i = 0; i < 3; i++) {
            var claimed = store.claimCleanup(UUID.randomUUID());
            if (claimed.isEmpty()) break;
            cleanSafely(claimed.get());
        }
        Path staging = root.resolve("staging");
        if (!Files.isDirectory(staging)) return;
        try (var paths = Files.list(staging)) {
            Instant cutoff = Instant.now().minusSeconds(24 * 60 * 60);
            paths.limit(1000).forEach(path -> {
                try {
                    if (Files.getLastModifiedTime(path).toInstant().isBefore(cutoff)) Files.deleteIfExists(path);
                } catch (IOException exception) { log.warn("Cannot clean upload staging file", exception); }
            });
        } catch (IOException exception) { log.warn("Cannot scan upload staging directory", exception); }
    }

    private void cleanSafely(UploadStore.CleanupJob job) {
        try {
            deleteTree(partsDir(job.id()));
            if (!"COMPLETED".equals(job.status())) deleteTree(mediaDir(job.id()));
            transaction.executeWithoutResult(tx -> {
                if (store.markClean(job)) store.removeParts(job.id());
            });
        } catch (IOException | RuntimeException exception) {
            String reason = exception instanceof AccessDeniedException
                    ? "文件访问权限不足，请检查存储目录权限"
                    : "文件或数据库清理失败，请检查磁盘及服务日志";
            log.warn("Upload cleanup failed for {} on attempt {}", job.id(), job.attempts(), exception);
            store.cleanupFailed(job, reason);
        }
    }

    private static void deleteTree(Path directory) throws IOException {
        if (!Files.exists(directory)) return;
        Files.walkFileTree(directory, new SimpleFileVisitor<>() {
            private int removed;

            private void yieldDisk() throws IOException {
                if (++removed % 32 != 0) return;
                try { Thread.sleep(100); }
                catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException("Upload cleanup interrupted");
                }
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.deleteIfExists(file);
                yieldDisk();
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFileFailed(Path file, IOException exception) throws IOException {
                if (exception instanceof NoSuchFileException) return FileVisitResult.CONTINUE;
                throw exception;
            }
            @Override public FileVisitResult postVisitDirectory(Path dir, IOException exception) throws IOException {
                if (exception != null && !(exception instanceof NoSuchFileException)) throw exception;
                Files.deleteIfExists(dir);
                yieldDisk();
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void move(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            throw new IOException("Upload storage must support atomic rename", exception);
        }
    }

    private Session require(UUID id, long owner, boolean lock) {
        return store.find(id, owner, lock).orElseThrow(() ->
                new BusinessException(BusinessException.Kind.NOT_FOUND, "上传任务不存在"));
    }

    private static void live(Session session) {
        if (!"UPLOADING".equals(session.status()) || !session.expiresAt().isAfter(Instant.now())) {
            throw conflict("上传任务已结束或过期");
        }
    }

    private UploadView view(Session s) {
        List<Integer> parts = "UPLOADING".equals(s.status())
                ? store.parts(s.id()).stream().map(Part::index).toList() : List.of();
        return new UploadView(s.id(), s.name(), s.size(), s.fingerprint(), s.chunkSize(), s.chunkCount(),
                s.status(), parts, s.expiresAt(), s.updatedAt());
    }

    private static int expectedSize(Session session, int index) {
        if (index < 0 || index >= session.chunkCount()) throw invalid("分片序号无效");
        return (int) Math.min(session.chunkSize(), session.size() - (long) index * session.chunkSize());
    }

    private Path partsDir(UUID id) { return root.resolve("parts").resolve(id.toString()); }
    private Path partPath(UUID id, int index) { return partsDir(id).resolve(index + ".part"); }
    private Path mediaDir(UUID id) { return mediaRoot.resolve(id.toString()); }

    private Path filePath(Session session) {
        String name = session.name();
        int dot = name.lastIndexOf('.');
        String extension = dot > 0 ? name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT) : "";
        return mediaDir(session.id()).resolve("file" + (extension.matches("[a-z0-9]{1,12}") ? "." + extension : ""));
    }

    private static String safeName(String value) {
        String name = value.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).trim();
        if (name.isBlank() || name.equals(".") || name.equals("..") || name.length() > 255
                || name.chars().anyMatch(c -> c < 32 || c == 127)) throw invalid("文件名无效");
        return name;
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException exception) { throw new IllegalStateException(exception); }
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(BusinessException.Kind.VALIDATION, message);
    }
    private static BusinessException conflict(String message) {
        return new BusinessException(BusinessException.Kind.CONFLICT, message);
    }
}
