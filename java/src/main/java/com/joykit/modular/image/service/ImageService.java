package com.joykit.modular.image.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.joykit.common.constants.ApiConstants;
import com.joykit.common.exception.BusinessException;
import com.joykit.common.exception.DatabaseWrites;
import com.joykit.common.result.PageResult;
import com.joykit.common.result.Result;
import com.joykit.common.util.Utils;
import com.joykit.modular.image.dto.ImageQueryDTO;
import com.joykit.modular.image.mapper.ImageMapper;
import com.joykit.modular.image.mapping.ImageMapping;
import com.joykit.modular.image.po.ImagePO;
import com.joykit.modular.image.vo.ImageSyncVO;
import com.joykit.modular.image.vo.ImageVO;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.FileImageInputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import org.springframework.web.util.UriUtils;

@Service
public class ImageService {

    private static final Logger LOG = LoggerFactory.getLogger(ImageService.class);
    /**
     * 可以扫描入库的图片扩展名及其响应类型。类型只按扩展名判断，不去读文件内容猜。
     */
    private static final Map<String, String> IMAGE_TYPES = Map.of(
            "jpg", MediaType.IMAGE_JPEG_VALUE,
            "jpeg", MediaType.IMAGE_JPEG_VALUE,
            "png", MediaType.IMAGE_PNG_VALUE,
            "gif", MediaType.IMAGE_GIF_VALUE,
            "bmp", "image/bmp",
            "webp", "image/webp",
            "svg", "image/svg+xml",
            "ico", "image/x-icon",
            "avif", "image/avif");
    /**
     * Java 自带解码器的格式，能生成缩略图；带透明通道的格式一律存成 PNG。
     */
    private static final Map<String, String> THUMBNAIL_TYPES = Map.of(
            "jpg", "jpg",
            "jpeg", "jpg",
            "png", "png",
            "gif", "png",
            "bmp", "png");
    private static final Set<String> SKIPPED_DIRECTORY_NAMES = Set.of(
            "system volume information", "$recycle.bin", "recycler", "config.msi", "recovery", ".trashes");
    private static final Pattern ID_PATTERN = Pattern.compile("[0-9a-fA-F-]{36}");
    /**
     * 缩略图最长边的像素数
     */
    private static final int THUMBNAIL_EDGE = 480;

    private final ImageMapper imageMapper;
    private final ImageMapping imageMapping;
    private final TransactionTemplate transaction;
    private final ImageSyncStatus syncStatus;
    private final ExecutorService syncExecutor;
    private final Path imageRoot;
    private final Path thumbnailDirectory;
    /**
     * Nginx 静态托管图片的地址前缀；未配置时为空串，原图改由本服务的接口返回
     */
    private final String publicBaseUrl;
    /**
     * 当前实例上是否有同步正在进行；同一时刻只允许一个
     */
    private final AtomicBoolean syncRunning = new AtomicBoolean();

    public ImageService(
            ImageMapper imageMapper,
            ImageMapping imageMapping,
            TransactionTemplate transaction,
            ImageSyncStatus syncStatus,
            @Qualifier("imageSyncExecutor") ExecutorService syncExecutor,
            @Value("${app.image.root:./data/images}") String imageRoot,
            @Value("${app.image.public-base-url:}") String publicBaseUrl,
            @Value("${app.image.thumbnail-directory:${java.io.tmpdir}/joykit-image-thumbnails}")
            String thumbnailDirectory) {
        this.imageMapper = imageMapper;
        this.imageMapping = imageMapping;
        this.transaction = transaction;
        this.syncStatus = syncStatus;
        this.syncExecutor = syncExecutor;
        this.imageRoot = Path.of(imageRoot).toAbsolutePath().normalize();
        // 拼接时要求前缀以 / 结尾，这里补齐，配置里写不写都可以
        String base = publicBaseUrl.strip();
        this.publicBaseUrl = base.isEmpty() || base.endsWith("/") ? base : base + "/";
        this.thumbnailDirectory = Path.of(thumbnailDirectory).toAbsolutePath().normalize();
    }

    /**
     * 可以直接写回响应的图片文件：磁盘路径和响应类型
     */
    public record ImageFile(Path path, String contentType) {
    }

    @Transactional(readOnly = true)
    public Result<PageResult<ImageVO>> findPage(ImageQueryDTO dto) {
        int pageIndex = dto.getPageIndex();
        int pageSize = dto.getPageSize();
        // 传 true 或者不传（null）都统计总数，只有显式传 false 才跳过
        boolean withCount = !Boolean.FALSE.equals(dto.getWithCount());
        var query = new LambdaQueryWrapper<ImagePO>();
        if (StringUtils.hasText(dto.getKeyword())) {
            String pattern = Utils.contains(dto.getKeyword());
            query.apply("name ILIKE {0} ESCAPE '!'", pattern);
        }
        // 同名文件可能分属不同子目录，补上 id 作为第二排序键，翻页时顺序才稳定
        query.orderByAsc(ImagePO::getName).orderByAsc(ImagePO::getId);

        Page<ImagePO> page = new Page<>(pageIndex, pageSize, withCount);
        Page<ImagePO> result = imageMapper.selectPage(page, query);
        List<ImageVO> list = result.getRecords().stream().map(this::toVo).toList();
        // 总数已知才回传，纯翻页时跳过统计，total 返回 null
        Long total = withCount ? result.getTotal() : null;
        PageResult<ImageVO> pageResult = new PageResult<>(total, list);
        return Result.success(pageResult);
    }

    /**
     * 最近一次同步的状态；这个实例启动后还没有同步过时 data 为 null
     */
    public Result<ImageSyncStatus.Event> syncState() {
        return Result.success(syncStatus.current());
    }

    /**
     * 发起一次同步并立即返回，同步在后台线程里执行；进展记录在 {@link ImageSyncStatus} 里，页面在同步期间定时查询。
     *
     * @return 本次同步的编号，与状态里的 id 一致
     */
    public Result<UUID> startSync() {
        // 同一时刻只跑一个同步：重复点击直接拒绝，等这一次结束再发起新的
        if (!syncRunning.compareAndSet(false, true)) {
            throw new BusinessException(BusinessException.Kind.CONFLICT, "图片同步正在进行中，请等待它完成");
        }
        UUID id = UUID.randomUUID();
        // 先记下“进行中”再把任务交给后台线程：后台线程写入的结果一定排在它后面
        syncStatus.update(ImageSyncStatus.Event.running(id));
        try {
            syncExecutor.execute(() -> runSync(id));
        } catch (RejectedExecutionException exception) {
            LOG.warn("图片同步任务未能启动", exception);
            syncRunning.set(false);
            syncStatus.update(ImageSyncStatus.Event.failed(id, "图片同步任务未能启动，请稍后重试"));
        }
        return Result.success(id);
    }

    /**
     * 后台线程里的同步主体：无论成败都记下一个结局
     */
    private void runSync(UUID id) {
        ImageSyncStatus.Event outcome;
        try {
            ImageSyncVO result = scanAndApply();
            outcome = ImageSyncStatus.Event.done(id, result);
        } catch (BusinessException exception) {
            // 业务异常的消息本来就是写给使用者看的（例如目录不存在），可以原样下发
            outcome = ImageSyncStatus.Event.failed(id, exception.getMessage());
        } catch (RuntimeException exception) {
            LOG.error("图片同步失败", exception);
            outcome = ImageSyncStatus.Event.failed(id, "图片同步失败，请稍后重试");
        }
        // 先解除“进行中”再记录结果：页面看到结果后立刻再次同步时不会被拒绝
        syncRunning.set(false);
        syncStatus.update(outcome);
    }

    /**
     * 同步图片目录到数据库（增量同步），阻塞到同步结束。
     * <p>
     * 目录扫描、读文件大小和图片头都在事务外完成：这些磁盘操作可能很久，包在事务里会一直占着一个数据库连接。
     * 事务里只做数据库写入，要么全部提交，要么整体回滚。做法与视频同步相同。
     */
    ImageSyncVO scanAndApply() {
        List<ScannedImage> files = scanImages();
        return transaction.execute(status -> applySync(files));
    }

    /**
     * 扫描到的图片文件：相对路径、文件名、大小和像素尺寸都在事务外读好
     */
    private record ScannedImage(String relativePath, String name, long size, Integer width, Integer height) {
    }

    private ImageSyncVO applySync(List<ScannedImage> files) {
        Instant now = Instant.now();
        // 1. 查出库里现有的全部图片记录
        List<ImagePO> rows = imageMapper.selectList(new LambdaQueryWrapper<>());
        // 2. 按图片 id 建成 Map，方便按 id 快速查找；处理过的文件会从 Map 里移除，
        //    最后剩下的就是库里有、磁盘上已经没有的记录
        Map<String, ImagePO> existing = new HashMap<>();
        for (ImagePO po : rows) {
            existing.put(po.getId(), po);
        }
        long inserted = 0;
        long updated = 0;
        // files 从磁盘上的读取图片
        // existing 从数据库读取的图片
        for (ScannedImage image : files) {
            String id = idFor(image.relativePath());
            ImagePO po = existing.remove(id);
            if (po == null) {
                ImagePO created = new ImagePO();
                created.setId(id);
                created.setName(image.name());
                created.setRelativePath(image.relativePath());
                created.setFileSize(image.size());
                created.setWidth(image.width());
                created.setHeight(image.height());
                created.setCreatedAt(now);
                created.setUpdatedAt(now);
                created.setSyncedAt(now);
                // 两次同步同时进行时，后到的那一个会撞上唯一约束，按冲突处理而不是报 500
                DatabaseWrites.write("图片记录已存在", () -> imageMapper.insert(created));
                inserted++;
            } else {
                // 路径不变时 id 不变，文件被替换后只有大小能说明内容变过
                boolean changed = image.size() != (po.getFileSize() == null ? 0 : po.getFileSize());
                po.setName(image.name());
                po.setRelativePath(image.relativePath());
                po.setFileSize(image.size());
                po.setWidth(image.width());
                po.setHeight(image.height());
                po.setSyncedAt(now);
                if (changed) {
                    po.setUpdatedAt(now);
                    updated++;
                    // 文件内容变了，按旧内容生成的缩略图不能再用了
                    deleteThumbnailQuietly(po);
                }
                imageMapper.updateById(po);
            }
        }

        // Map 里剩下的都是“库里有、磁盘上找不到”的记录
        long removed = existing.isEmpty() ? 0 : imageMapper.deleteBatchIds(existing.keySet());
        // 删掉这些记录对应的缩略图缓存
        for (ImagePO po : existing.values()) {
            deleteThumbnailQuietly(po);
        }

        Long total = imageMapper.selectCount(new LambdaQueryWrapper<>());
        LOG.info("图片同步完成: 扫描 {}, 新增 {}, 更新 {}, 移除 {}, 库内 {}",
                files.size(), inserted, updated, removed, total);
        return new ImageSyncVO(
                files.size(),
                inserted,
                updated,
                removed,
                total == null ? 0 : total);
    }

    private List<ScannedImage> scanImages() {
        if (!Files.isDirectory(imageRoot)) {
            throw new BusinessException(BusinessException.Kind.VALIDATION,
                    "图片目录不存在或不是目录: " + imageRoot);
        }
        List<Path> files = new ArrayList<>();
        // 收集图片路径
        collectImages(imageRoot, files);
        // 排序
        sortFiles(files);

        List<ScannedImage> scanned = new ArrayList<>(files.size());
        for (Path path : files) {
            // 读不到大小（被占用、没有权限）就记 0，不让整个同步失败
            long size = 0;
            try {
                size = Files.size(path);
            } catch (IOException exception) {
                LOG.warn("无法读取文件大小 {}: {}", path, exception.getMessage());
            }
            int[] pixels = pixels(path);
            scanned.add(new ScannedImage(
                    imageRoot.relativize(path).toString(),
                    path.getFileName().toString(),
                    size,
                    pixels == null ? null : pixels[0],
                    pixels == null ? null : pixels[1]));
        }
        return scanned;
    }

    /**
     * 同步前按相对路径不区分大小写排好序，保证每次同步的处理顺序一致
     */
    private void sortFiles(List<Path> files) {
        //String.CASE_INSENSITIVE_ORDER 路径不区分大小写排
        files.sort(Comparator.<Path, String>comparing(
                path -> imageRoot.relativize(path).toString(), String.CASE_INSENSITIVE_ORDER));
    }

    /**
     * 递归遍历目录，把图片文件追加到 result。
     * 读不了的目录（权限、被占用等）只记 warn 日志并跳过，不中断整个同步。
     */
    private void collectImages(Path directory, List<Path> result) {
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory)) {
            for (Path path : stream) {
                // NOFOLLOW_LINKS：不跟随符号链接判断目录，避免链接指回上层造成无限递归
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                    if (!isSkippedDirectory(path)) {
                        collectImages(path, result);
                    }
                } else if (Files.isRegularFile(path) && isImage(path)) {
                    result.add(path.toAbsolutePath().normalize());
                }
            }
        } catch (IOException | DirectoryIteratorException | SecurityException exception) {
            LOG.warn("跳过无法读取的目录 {}: {}", directory, exception.getMessage());
        }
    }

    private boolean isSkippedDirectory(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return SKIPPED_DIRECTORY_NAMES.contains(name);
    }

    private static boolean isImage(Path path) {
        return IMAGE_TYPES.containsKey(extension(path.getFileName().toString()));
    }

    /**
     * 取最后一个 '.' 之后的扩展名并转成小写；没有扩展名时返回空串
     */
    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String idFor(String relative) {
        return UUID.nameUUIDFromBytes(relative.getBytes(StandardCharsets.UTF_8)).toString();
    }

    /**
     * 缩略图缓存文件：jpg 来源存成 JPEG，其余能解码的格式存成 PNG（保留透明通道）
     */
    private static Path thumbnailPath(Path directory, ImagePO po) {
        // 1. 取原图扩展名，查出它对应的缩略图格式（jpg / png）
        String ext = extension(po.getName());
        String thumbnailType = THUMBNAIL_TYPES.get(ext);
        // 2. jpg 存成 jpeg，其余能解码的格式存成 png（保留透明通道）
        String format = "jpg".equals(thumbnailType) ? "jpg" : "png";
        // 3. 用图片 id 作为缓存文件名
        String fileName = po.getId() + "." + format;
        return directory.resolve(fileName);
    }

    private void deleteThumbnailQuietly(ImagePO po) {
        try {
            Files.deleteIfExists(thumbnailPath(thumbnailDirectory, po));
        } catch (IOException exception) {
            // 缩略图只是缓存，删不掉也只是多占一点磁盘
            LOG.warn("删除图片缩略图失败 {}: {}", po.getId(), exception.getMessage());
        }
    }

    public ImageFile thumbnail(String id) {
        ImagePO po = requireImage(id);
        // 原图片路径
        Path source = resolveFile(po);

        // 组装缩略图路径
        Path cached = thumbnailPath(thumbnailDirectory, po);
        String extension = extension(po.getName());


        // 磁盘中生成真实的缩略图文件
        // isRegularFile 用来判断这个路径存在、且是一个普通文件, 如果是普通文件 说明这个文件存在
        if (!Files.isRegularFile(cached) && THUMBNAIL_TYPES.containsKey(extension)) {
            generateThumbnail(source, cached, extension);
        }

        // 返回缩略图
        // 缩略图已就绪：jpg 来源存成 JPEG，其余存成 PNG（保留透明通道）
        if (Files.isRegularFile(cached)) {
            return new ImageFile(cached, "jpg".equals(extension) ? MediaType.IMAGE_JPEG_VALUE : MediaType.IMAGE_PNG_VALUE);
        }
        // 没有缩略图（格式无法解码、文件损坏）时退回原图
        return new ImageFile(source, IMAGE_TYPES.get(extension));
    }

    private ImagePO requireImage(String id) {
        if (id == null) {
            throw notFound();
        }
        ImagePO po = imageMapper.selectById(id);
        // relative_path 为空说明记录还没登记到文件，和不存在一样处理
        if (po == null || po.getRelativePath() == null) {
            throw notFound();
        }
        return po;
    }

    private Path resolveFile(ImagePO po) {
        Path path = imageRoot.resolve(po.getRelativePath()).toAbsolutePath().normalize();

        return path;
    }

    private ImageVO toVo(ImagePO po) {
        String base = ApiConstants.API_PREFIX + "/images/" + po.getId();
        // 图片文件由 Nginx 静态托管时，原图直接拼出它的地址；相对路径里的分隔符统一成 /，再做 URL 编码
        String publicUrl = publicBaseUrl.isEmpty() ? null
                : publicBaseUrl + UriUtils.encodePath(
                po.getRelativePath().replace(File.separatorChar, '/'), StandardCharsets.UTF_8);
        // 只拼路径，不检查文件是否还在：列表展示不该因为磁盘上少了某个文件而失败
        String absolutePath = imageRoot.resolve(po.getRelativePath()).toAbsolutePath().normalize().toString();
        return imageMapping.poToVo(po, urlFor(base + "/thumbnail"), publicUrl, absolutePath);
    }

    private static String urlFor(String path) {
        return ServletUriComponentsBuilder.fromCurrentContextPath().path(path).toUriString();
    }

    private static BusinessException notFound() {
        return new BusinessException(BusinessException.Kind.NOT_FOUND, "图片文件不存在");
    }

    /**
     * 只读图片头部的宽高，不解码整张图；格式无法识别或文件损坏时返回 null
     */
    private static int[] pixels(Path file) {
        try (FileImageInputStream input = new FileImageInputStream(file.toFile())) {
            // 解码器
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                // 第三个参数 useSeek=true：允许按需跳转读取头/尾元数据，本身不解码像素
                reader.setInput(input, true, true);
                return new int[]{reader.getWidth(0), reader.getHeight(0)};
            } finally {
                reader.dispose();
            }
        } catch (IOException exception) {
            return null;
        }
    }

    /**
     * 生成缩略图并缓存到 target；失败时只记日志，由调用方退回原图
     */
    private void generateThumbnail(Path source, Path target, String extension) {
        Path temp = null;
        try {
            String format = THUMBNAIL_TYPES.get(extension);
            BufferedImage decoded = readReduced(source);
            if (decoded == null) {
                return;
            }
            Files.createDirectories(thumbnailDirectory);
            // 先写临时文件再原子重命名：并发请求不会读到写了一半的缩略图
            temp = Files.createTempFile(thumbnailDirectory, "thumb-", "." + format);
            // JPEG 不支持透明通道，透明部分按白底处理
            BufferedImage thumbnail = scale(decoded, "jpg".equals(format));

            // ImageIO.write作用是把内存里的 BufferedImage 按指定格式编码并写到文件
            if (!ImageIO.write(thumbnail, format, temp.toFile())) {
                return;
            }

            // 把写完整的临时文件原子地改名成最终缓存文件：
            // REPLACE_EXISTING 允许覆盖旧缓存，ATOMIC_MOVE 保证一步切换、并发请求不会读到半截文件
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);

            temp = null;
        } catch (IOException | RuntimeException exception) {
            LOG.warn("生成图片缩略图失败 {}: {}", source, exception.getMessage());
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException exception) {
                    LOG.warn("删除临时缩略图失败 {}: {}", temp, exception.getMessage());
                }
            }
        }
    }

    /**
     * 解码整张图。大图先按比例跳过像素采样，解码后最多比目标尺寸大一倍，再精缩到目标尺寸。
     */
    private static BufferedImage readReduced(Path source) throws IOException {
        try (FileImageInputStream input = new FileImageInputStream(source.toFile())) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                // 1. 读原图的宽和高（只从图片头读，不解码像素）
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                // 2. 取较长的一边（像素数）
                int longestEdge = Math.max(width, height);
                // 3. 算采样步长：每 sample 个像素取 1 个，使解码结果最长边约等于缩略图尺寸；至少为 1
                int sample = Math.max(1, longestEdge / THUMBNAIL_EDGE);
                ImageReadParam param = reader.getDefaultReadParam();
                // 4. 设置解码时的子采样：横竖都每隔 sample 个像素取 1 个，偏移 0 表示从第一个像素开始。
                //    这样解码器直接产出缩小后的图，不会把整张原图解码进内存
                param.setSourceSubsampling(sample, sample, 0, 0);
                // 5. 按上面的采样参数解码第 0 帧（静态图只有一帧），返回缩小后的 BufferedImage
                return reader.read(0, param);
            } finally {
                reader.dispose();
            }
        }
    }

    /**
     * 等比缩放到最长边不超过 THUMBNAIL_EDGE；小图不放大
     */
    private static BufferedImage scale(BufferedImage source, boolean opaque) {
        // 1. 取原图较长的一边
        int longestEdge = Math.max(source.getWidth(), source.getHeight());
        // 2. 算理想缩放比例：让最长边恰好缩到 THUMBNAIL_EDGE
        double rawRatio = (double) THUMBNAIL_EDGE / longestEdge;
        // 3. 比例最多为 1，保证小图不放大（只缩不放）
        double ratio = Math.min(1.0, rawRatio);

        // 4. 按比例算出目标宽高
        int width = (int) Math.round(source.getWidth() * ratio);
        int height = (int) Math.round(source.getHeight() * ratio);

        // 5. 建目标画布：opaque（JPEG 无透明通道）用 RGB，其余用 ARGB 保留透明通道
        BufferedImage target = new BufferedImage(width, height,
                opaque ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = target.createGraphics();
        try {
            // 6. 用双三次插值和高质量渲染，缩放后画质更好
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            // 7. JPEG 不支持透明，先铺白底，避免透明区域变成黑色
            if (opaque) {
                graphics.setColor(java.awt.Color.WHITE);
                graphics.fillRect(0, 0, width, height);
            }
            // 8. 把原图按目标尺寸画进画布，完成缩放
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return target;
    }
}
