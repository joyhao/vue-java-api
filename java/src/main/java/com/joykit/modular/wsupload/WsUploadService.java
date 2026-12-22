package com.joykit.modular.wsupload;

import com.joykit.common.exception.BusinessException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** WebSocket upload storage. No HTTP upload tables or directories are shared. */
@Slf4j
@Service
public class WsUploadService {
    public static final int PART_SIZE = 4 * 1024 * 1024;
    private static final long MAX_SIZE = 20L * 1024 * 1024 * 1024;
    private static final HexFormat HEX = HexFormat.of();
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final Path root;
    private final Path mediaRoot;
    private final ExecutorService cleanupExecutor;
    private final AtomicBoolean cleaning = new AtomicBoolean();

    public record View(UUID id, String name, long size, String fingerprint, int partSize,
                       int partCount, String status, List<Integer> uploadedParts) {}
    public record CleanupFailure(UUID id, String name, int attempts) {}
    private record Session(UUID id, long owner, String name, long size, String fingerprint,
                           int count, String status, Instant expires) {}

    public WsUploadService(JdbcTemplate db, TransactionTemplate tx,
                           @Qualifier("wsUploadCleanupExecutor") ExecutorService cleanupExecutor,
                           @Value("${app.ws-upload.root:./data/ws-uploads}") String root,
                           @Value("${app.video.root}") String videoRoot) {
        this.db = db;
        this.tx = tx;
        this.cleanupExecutor = cleanupExecutor;
        this.root = Path.of(root).toAbsolutePath().normalize();
        this.mediaRoot = Path.of(videoRoot).toAbsolutePath().normalize().resolve("uploads");
    }

    private static BusinessException error(BusinessException.Kind kind, String message) {
        return new BusinessException(kind, message);
    }
    private static BusinessException conflict(String message) { return error(BusinessException.Kind.CONFLICT, message); }
    private static Session map(ResultSet rs, int row) throws SQLException {
        return new Session(rs.getObject("id", UUID.class), rs.getLong("owner_id"), rs.getString("file_name"),
                rs.getLong("file_size"), rs.getString("fingerprint"), rs.getInt("part_count"),
                rs.getString("status"), rs.getTimestamp("expires_at").toInstant());
    }
    private Session find(long owner, UUID id, boolean lock) {
        return db.query("SELECT * FROM public.ws_upload_session WHERE id = ? AND owner_id = ?" +
                        (lock ? " FOR UPDATE" : ""), WsUploadService::map, id, owner).stream().findFirst()
                .orElseThrow(() -> error(BusinessException.Kind.NOT_FOUND, "WebSocket 上传任务不存在"));
    }
    private List<Integer> parts(UUID id) {
        return db.queryForList("SELECT part_index FROM public.ws_upload_part WHERE upload_id = ? ORDER BY part_index",
                Integer.class, id);
    }
    private View view(Session s) {
        return new View(s.id(), s.name(), s.size(), s.fingerprint(), PART_SIZE, s.count(), s.status(),
                "UPLOADING".equals(s.status()) ? parts(s.id()) : List.of());
    }
    private static void live(Session s) {
        if (!"UPLOADING".equals(s.status()) || !s.expires().isAfter(Instant.now())) throw conflict("上传任务已结束或过期");
    }
    public View create(long owner, String name, long size, String fingerprint) {
        if (name == null || name.isBlank() || name.length() > 255 || name.chars().anyMatch(c -> c < 32 || c == 127)
                || size < 1 || size > MAX_SIZE || fingerprint == null || !fingerprint.matches("[a-f0-9]{64}")) {
            throw error(BusinessException.Kind.VALIDATION, "文件信息无效");
        }
        return tx.execute(status -> {
            db.queryForObject("SELECT 1 FROM (SELECT pg_advisory_xact_lock(73922, ?)) AS locked",
                    Integer.class, (int) (owner ^ (owner >>> 32)));
            Long count = db.queryForObject("""
                    SELECT count(*) FROM public.ws_upload_session
                    WHERE owner_id = ? AND status = 'UPLOADING' AND expires_at > now()
                    """, Long.class, owner);
            Long bytes = db.queryForObject("""
                    SELECT COALESCE(sum(file_size), 0)::bigint FROM public.ws_upload_session
                    WHERE owner_id = ? AND (status = 'COMPLETED' OR (status = 'UPLOADING' AND expires_at > now()))
                    """, Long.class, owner);
            if (count >= 10 || bytes > 100L * 1024 * 1024 * 1024 - size) throw conflict("上传任务或容量已达到上限");
            UUID id = UUID.randomUUID();
            int n = (int) ((size + PART_SIZE - 1) / PART_SIZE);
            db.update("""
                    INSERT INTO public.ws_upload_session(id, owner_id, file_name, file_size, fingerprint, part_count, status)
                    VALUES (?, ?, ?, ?, ?, ?, 'UPLOADING')
                    """, id, owner, name, size, fingerprint, n);
            return view(find(owner, id, false));
        });
    }
    public View get(long owner, UUID id) { return view(find(owner, id, false)); }
    public List<View> list(long owner, int page) {
        if (page < 1 || page > 100000) throw error(BusinessException.Kind.VALIDATION, "页码无效");
        return db.query("""
                SELECT * FROM public.ws_upload_session WHERE owner_id = ?
                AND (status = 'COMPLETED' OR (status = 'UPLOADING' AND expires_at > now()))
                ORDER BY updated_at DESC, id LIMIT 50 OFFSET ?
                """, WsUploadService::map, owner, (page - 1) * 50).stream().map(this::view).toList();
    }
    private Path directory(UUID id) { return root.resolve(id.toString()); }
    private Path part(UUID id, int index) { return directory(id).resolve("parts").resolve(index + ".part"); }
    private Path mediaDirectory(UUID id) { return mediaRoot.resolve(id.toString()); }
    private Path mediaFile(Session s) {
        int dot = s.name().lastIndexOf('.');
        String extension = dot > 0 ? s.name().substring(dot + 1).toLowerCase(java.util.Locale.ROOT) : "";
        return mediaDirectory(s.id()).resolve("file" + (extension.matches("[a-z0-9]{1,12}") ? "." + extension : ""));
    }
    private static byte[] digest(byte[] data) { return sha256().digest(data); }
    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static void move(Path from, Path to) throws IOException {
        Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
    public void put(long owner, UUID id, ByteBuffer frame) {
        if (frame.remaining() < 37 || frame.remaining() > PART_SIZE + 36) throw conflict("分片长度无效");
        int index = frame.getInt();
        byte[] expectedHash = new byte[32];
        frame.get(expectedHash);
        byte[] data = new byte[frame.remaining()];
        frame.get(data);
        if (!MessageDigest.isEqual(expectedHash, digest(data))) throw conflict("分片校验失败");
        String hash = HEX.formatHex(expectedHash);
        Session initial = find(owner, id, false);
        live(initial);
        if (index < 0 || index >= initial.count() || data.length != Math.min(PART_SIZE, initial.size() - (long) index * PART_SIZE)) {
            throw conflict("分片序号或大小无效");
        }
        Path temp = null;
        try {
            Path staging = root.resolve(".incoming");
            Files.createDirectories(staging);
            temp = Files.createTempFile(staging, "part-", ".tmp");
            // Write each part independently before taking the short session lock.
            Files.write(temp, data);
            Path staged = temp;
            tx.executeWithoutResult(status -> {
                Session s = find(owner, id, true);
                live(s);
                List<String> existing = db.queryForList(
                        "SELECT sha256 FROM public.ws_upload_part WHERE upload_id = ? AND part_index = ?",
                        String.class, id, index);
                if (!existing.isEmpty() && !existing.getFirst().equals(hash)) throw conflict("分片内容与已保存内容不同");
                if (!existing.isEmpty() && Files.isRegularFile(part(id, index))) return;
                try {
                    Path target = part(id, index);
                    Files.createDirectories(target.getParent());
                    move(staged, target);
                } catch (IOException e) { throw new UncheckedIOException(e); }
                db.update("""
                        INSERT INTO public.ws_upload_part(upload_id, part_index, sha256) VALUES (?, ?, ?)
                        ON CONFLICT (upload_id, part_index) DO NOTHING
                        """, id, index, hash);
                db.update("""
                        UPDATE public.ws_upload_session SET updated_at = now(), expires_at = now() + interval '7 days'
                        WHERE id = ?
                        """, id);
            });
        } catch (IOException e) { throw new UncheckedIOException(e); }
        finally {
            if (temp != null) try { Files.deleteIfExists(temp); } catch (IOException e) { log.warn("Temporary file cleanup failed", e); }
        }
    }
    public View complete(long owner, UUID id) {
        return tx.execute(status -> {
            Session s = find(owner, id, true);
            if ("COMPLETED".equals(s.status())) return view(s);
            live(s);
            List<Integer> indexes = parts(id);
            if (indexes.size() != s.count()) throw conflict("分片尚未上传完整");
            Path temp = null;
            try {
                Files.createDirectories(mediaDirectory(id));
                temp = Files.createTempFile(mediaDirectory(id), "assembling-", ".tmp");
                MessageDigest tree = sha256();
                try (OutputStream out = Files.newOutputStream(temp)) {
                    byte[] buffer = new byte[64 * 1024];
                    for (int i = 0; i < s.count(); i++) {
                        if (indexes.get(i) != i) throw conflict("分片记录不完整");
                        MessageDigest partHash = sha256();
                        long length = 0;
                        try (InputStream in = Files.newInputStream(part(id, i))) {
                            int read;
                            while ((read = in.read(buffer)) != -1) {
                                out.write(buffer, 0, read); partHash.update(buffer, 0, read); length += read;
                            }
                        }
                        if (length != Math.min(PART_SIZE, s.size() - (long) i * PART_SIZE)) throw conflict("分片大小错误");
                        tree.update(partHash.digest());
                    }
                }
                if (!HEX.formatHex(tree.digest()).equals(s.fingerprint())) throw conflict("文件指纹校验失败");
                move(temp, mediaFile(s));
                db.update("UPDATE public.ws_upload_session SET status = 'COMPLETED', updated_at = now() WHERE id = ?", id);
                return view(find(owner, id, false));
            } catch (IOException e) { throw new UncheckedIOException(e); }
            finally {
                if (temp != null) try { Files.deleteIfExists(temp); } catch (IOException e) { log.warn("Assembly cleanup failed", e); }
            }
        });
    }
    public void delete(long owner, UUID id) {
        tx.executeWithoutResult(status -> {
            Session s = find(owner, id, true);
            if (!"CANCELED".equals(s.status())) db.update("""
                    UPDATE public.ws_upload_session SET status = 'CANCELED', cleaned = false,
                      cleanup_attempts = 0, updated_at = now() WHERE id = ?
                    """, id);
        });
    }
    public Path download(long owner, UUID id) {
        Session s = find(owner, id, false);
        Path path = mediaFile(s);
        if (!Files.isRegularFile(path)) path = directory(id).resolve("content");
        if (!"COMPLETED".equals(s.status()) || !Files.isRegularFile(path)) {
            throw conflict("文件尚未完成或不可用");
        }
        return path;
    }
    public List<CleanupFailure> cleanupFailures(long owner) {
        return db.query("""
                SELECT id, file_name, cleanup_attempts FROM public.ws_upload_session
                WHERE owner_id = ? AND NOT cleaned AND cleanup_attempts >= 3
                ORDER BY updated_at DESC LIMIT 50
                """, (rs, row) -> new CleanupFailure(rs.getObject("id", UUID.class),
                rs.getString("file_name"), rs.getInt("cleanup_attempts")), owner);
    }
    public void retryCleanup(long owner, UUID id) {
        int changed = db.update("""
                UPDATE public.ws_upload_session SET cleanup_attempts = 0
                WHERE id = ? AND owner_id = ? AND NOT cleaned AND cleanup_attempts >= 3 AND status <> 'UPLOADING'
                """, id, owner);
        if (changed == 0) throw conflict("当前任务无法重新清理");
    }

    @Scheduled(fixedDelayString = "${app.ws-upload.cleanup-interval-ms:60000}", initialDelay = 60000)
    public void cleanup() {
        if (!cleaning.compareAndSet(false, true)) return;
        try {
            cleanupExecutor.execute(() -> {
                try { cleanStaging(); cleanOne(); }
                catch (RuntimeException e) { log.warn("WebSocket upload cleanup cycle failed", e); }
                finally { cleaning.set(false); }
            });
        } catch (RejectedExecutionException e) { cleaning.set(false); }
    }
    private void cleanStaging() {
        Path staging = root.resolve(".incoming");
        if (!Files.isDirectory(staging)) return;
        try (var files = Files.list(staging)) {
            for (Path path : files.filter(p -> p.getFileName().toString().startsWith("part-"))
                    .filter(p -> {
                        try { return Files.getLastModifiedTime(p).toInstant().isBefore(Instant.now().minusSeconds(86400)); }
                        catch (IOException e) { return false; }
                    }).limit(32).toList()) {
                try { Files.deleteIfExists(path); }
                catch (IOException e) { log.warn("Staged part cleanup failed", e); }
            }
        } catch (IOException e) { log.warn("Staging scan failed", e); }
    }
    private void cleanOne() {
        // One task per cycle, with bounded retries. The row lock also protects multiple instances.
        tx.executeWithoutResult(status -> {
            db.update("""
                    UPDATE public.ws_upload_session SET status = 'CANCELED', updated_at = now()
                    WHERE status = 'UPLOADING' AND expires_at <= now()
                    """);
            List<Session> candidates = db.query("""
                    SELECT * FROM public.ws_upload_session WHERE status <> 'UPLOADING'
                    AND NOT cleaned AND cleanup_attempts < 3 ORDER BY updated_at LIMIT 1 FOR UPDATE SKIP LOCKED
                    """, WsUploadService::map);
            if (candidates.isEmpty()) return;
            Session s = candidates.getFirst();
            try {
                Path target = "COMPLETED".equals(s.status()) ? directory(s.id()).resolve("parts") : directory(s.id());
                deleteTree(target);
                if ("CANCELED".equals(s.status())) deleteTree(mediaDirectory(s.id()));
                db.update("DELETE FROM public.ws_upload_part WHERE upload_id = ?", s.id());
                if ("CANCELED".equals(s.status())) {
                    db.update("DELETE FROM public.ws_upload_session WHERE id = ? AND status = 'CANCELED'", s.id());
                } else {
                    db.update("UPDATE public.ws_upload_session SET cleaned = true WHERE id = ?", s.id());
                }
            } catch (IOException e) {
                log.warn("WebSocket upload cleanup failed for {}", s.id(), e);
                db.update("UPDATE public.ws_upload_session SET cleanup_attempts = cleanup_attempts + 1 WHERE id = ?", s.id());
            }
        });
    }
    private void deleteTree(Path target) throws IOException {
        if (!Files.exists(target)) return;
        try (var paths = Files.walk(target)) {
            int count = 0;
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
                if (++count % 32 == 0) {
                    try { Thread.sleep(100); }
                    catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IOException("Cleanup interrupted", e);
                    }
                }
            }
        }
    }
}
