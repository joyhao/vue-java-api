package com.joykit.modular.image.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.joykit.common.exception.BusinessException;
import com.joykit.modular.image.dto.ImageQueryDTO;
import com.joykit.modular.image.mapper.ImageMapper;
import com.joykit.modular.image.mapping.ImageMapping;
import com.joykit.modular.image.po.ImagePO;
import com.joykit.modular.image.vo.ImageVO;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@ExtendWith(MockitoExtension.class)
class ImageServiceTest {

    @TempDir
    Path tempDirectory;

    @Mock
    ImageMapper imageMapper;

    @Mock
    PlatformTransactionManager transactionManager;

    @Mock
    ImageSyncStatus syncStatus;

    @Captor
    ArgumentCaptor<Page<ImagePO>> pageQuery;

    /** 测试用的同步执行器：默认在当前线程里立即执行，也可以先攒着由测试决定何时执行 */
    private final SyncExecutor executor = new SyncExecutor();

    private Path images;
    private ImageService service;

    @BeforeEach
    void setUp() throws Exception {
        images = Files.createDirectory(tempDirectory.resolve("images"));
        service = new ImageService(
                imageMapper,
                new ImageMapping(),
                new TransactionTemplate(transactionManager),
                syncStatus,
                executor,
                images.toString(),
                "",
                tempDirectory.resolve("thumbnails").toString());
        lenient().when(transactionManager.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setScheme("http");
        request.setServerName("localhost");
        request.setServerPort(9007);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void findPageReadsFromDatabase() {
        ImagePO po = stored("alpha.png", 1024L);
        po.setWidth(640);
        po.setHeight(480);
        Page<ImagePO> page = new Page<>(1, 10);
        page.setRecords(List.of(po));
        page.setTotal(1);
        when(imageMapper.selectPage(any(), any())).thenReturn(page);

        var result = service.findPage(new ImageQueryDTO()).getData();

        assertEquals(1, result.getTotal());
        ImageVO vo = result.getList().getFirst();
        assertEquals("alpha.png", vo.name());
        assertEquals("alpha.png", vo.relativePath());
        assertEquals(images.resolve("alpha.png").toString(), vo.absolutePath());
        assertEquals(1024, vo.size());
        assertEquals(640, vo.width());
        assertEquals(480, vo.height());
        assertEquals("http://localhost:9007/api/images/" + po.getId() + "/thumbnail", vo.thumbnailUrl());
        assertEquals("http://localhost:9007/api/images/" + po.getId() + "/content", vo.contentUrl());
        // 没有配置 Nginx 静态托管：原图由本服务返回
        assertNull(vo.publicUrl());
    }

    @Test
    void originalImagesLinkToNginxWhenItIsConfigured() {
        ImageService hosted = new ImageService(
                imageMapper,
                new ImageMapping(),
                new TransactionTemplate(transactionManager),
                syncStatus,
                executor,
                images.toString(),
                "http://localhost:9528/img",
                tempDirectory.resolve("thumbnails").toString());
        ImagePO po = stored("壁纸/风景 图.png", 1L);
        Page<ImagePO> page = new Page<>(1, 10);
        page.setRecords(List.of(po));
        when(imageMapper.selectPage(any(), any())).thenReturn(page);

        ImageVO vo = hosted.findPage(new ImageQueryDTO()).getData().getList().getFirst();

        // 前缀末尾的 / 自动补齐；路径分隔符统一成 /，中文和空格按 URL 编码
        assertEquals("壁纸/风景 图.png", vo.relativePath());
        assertEquals(images.resolve("壁纸/风景 图.png").toString(), vo.absolutePath());
        assertEquals("http://localhost:9528/img/%E5%A3%81%E7%BA%B8/%E9%A3%8E%E6%99%AF%20%E5%9B%BE.png", vo.publicUrl());
        assertEquals("http://localhost:9007/api/images/" + po.getId() + "/content", vo.contentUrl());
        verify(imageMapper).selectPage(pageQuery.capture(), any());
        assertTrue(pageQuery.getValue().searchCount());
    }

    @Test
    void findPageSkipsCountingWhenNotRequested() {
        when(imageMapper.selectPage(any(), any())).thenReturn(new Page<>(2, 10));
        ImageQueryDTO dto = new ImageQueryDTO();
        dto.setPageIndex(2);
        dto.setWithCount(false);

        var result = service.findPage(dto).getData();

        // 总数已知，只换页码：服务端不统计，响应里也不带总数
        assertNull(result.getTotal());
        verify(imageMapper).selectPage(pageQuery.capture(), any());
        assertEquals(2, pageQuery.getValue().getCurrent());
        assertFalse(pageQuery.getValue().searchCount());
    }

    @Test
    void syncScansDirectoryBeforeOpeningTransaction() throws Exception {
        Path file = writePng("alpha.png", 8, 4);
        long fileSize = Files.size(file);
        when(transactionManager.getTransaction(any())).thenAnswer(call -> {
            // 开事务的那一刻目录已经不在了：扫描必须在此之前做完，否则同步会直接失败
            Files.delete(images.resolve("alpha.png"));
            Files.delete(images);
            return new SimpleTransactionStatus();
        });
        when(imageMapper.selectList(any())).thenReturn(List.of());

        var result = service.scanAndApply();

        assertEquals(1, result.scanned());
        assertEquals(1, result.inserted());
        // 文件信息在开事务前就已经读好：事务里目录已经没了，照样能完整入库
        var inserted = ArgumentCaptor.forClass(ImagePO.class);
        verify(imageMapper).insert(inserted.capture());
        assertEquals("alpha.png", inserted.getValue().getName());
        assertEquals("alpha.png", inserted.getValue().getRelativePath());
        assertEquals(fileSize, inserted.getValue().getFileSize());
        assertEquals(8, inserted.getValue().getWidth());
        assertEquals(4, inserted.getValue().getHeight());
        verify(transactionManager).commit(any());
        verify(transactionManager, never()).rollback(any());
    }

    @Test
    void syncRollsBackWhenAWriteFails() throws Exception {
        writePng("alpha.png", 8, 4);
        when(imageMapper.selectList(any())).thenReturn(List.of());
        when(imageMapper.insert(any(ImagePO.class))).thenThrow(new IllegalStateException("write failed"));

        assertThrows(IllegalStateException.class, () -> service.scanAndApply());

        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void syncRemovesRecordsWhoseFilesAreGone() throws Exception {
        ImagePO gone = stored("gone.png", 10L);
        when(imageMapper.selectList(any())).thenReturn(List.of(gone));
        when(imageMapper.deleteBatchIds(any())).thenReturn(1);
        writePng("kept.png", 8, 4);

        var result = service.scanAndApply();

        // 磁盘上只剩 kept.png：新增 1 条，库里那条 gone.png 对应的记录被移除
        assertEquals(1, result.scanned());
        assertEquals(1, result.inserted());
        assertEquals(1, result.removed());
        verify(imageMapper).deleteBatchIds(Set.of(gone.getId()));
        verify(imageMapper, never()).updateById(any(ImagePO.class));
    }

    @Test
    void startSyncPublishesRunningAndThenTheResult() throws Exception {
        writePng("alpha.png", 8, 4);
        when(imageMapper.selectList(any())).thenReturn(List.of());

        UUID id = service.startSync().getData();

        // 执行器在当前线程里跑完了任务：先推送“进行中”，再推送结果，编号都与发起时返回的一致
        var events = ArgumentCaptor.forClass(ImageSyncStatus.Event.class);
        verify(syncStatus, times(2)).update(events.capture());
        assertEquals(
                List.of(ImageSyncStatus.Status.RUNNING, ImageSyncStatus.Status.DONE),
                events.getAllValues().stream().map(ImageSyncStatus.Event::status).toList());
        assertEquals(id, events.getAllValues().get(1).id());
        assertEquals(1, events.getAllValues().get(1).result().scanned());
    }

    @Test
    void startSyncRejectsASecondRunUntilTheFirstOneHasFinished() throws Exception {
        executor.defer();
        writePng("alpha.png", 8, 4);
        when(imageMapper.selectList(any())).thenReturn(List.of());

        service.startSync();
        BusinessException conflict = assertThrows(BusinessException.class, () -> service.startSync());
        assertEquals(BusinessException.Kind.CONFLICT, conflict.kind());
        verify(syncStatus, times(1)).update(any());

        executor.runPending();

        verify(syncStatus, times(2)).update(any());
        // 上一次同步结束后可以再次发起
        service.startSync();
        verify(syncStatus, times(4)).update(any());
    }

    @Test
    void startSyncReportsAMissingDirectoryAsAFailedResult() throws Exception {
        Files.delete(images);

        service.startSync();

        // 目录不存在是使用者能处理的问题，原因原样下发
        var events = ArgumentCaptor.forClass(ImageSyncStatus.Event.class);
        verify(syncStatus, times(2)).update(events.capture());
        ImageSyncStatus.Event outcome = events.getAllValues().get(1);
        assertEquals(ImageSyncStatus.Status.FAILED, outcome.status());
        assertTrue(outcome.message().contains("图片目录不存在"));
    }

    @Test
    void startSyncReportsAnUnexpectedFailureWithoutInternalDetails() throws Exception {
        writePng("alpha.png", 8, 4);
        when(imageMapper.selectList(any())).thenReturn(List.of());
        when(imageMapper.insert(any(ImagePO.class))).thenThrow(new IllegalStateException("write failed"));

        service.startSync();

        var events = ArgumentCaptor.forClass(ImageSyncStatus.Event.class);
        verify(syncStatus, times(2)).update(events.capture());
        ImageSyncStatus.Event outcome = events.getAllValues().get(1);
        assertEquals(ImageSyncStatus.Status.FAILED, outcome.status());
        assertEquals("图片同步失败，请稍后重试", outcome.message());
    }

    @Test
    void thumbnailIsScaledOnceAndCachedOnDisk() throws Exception {
        Path source = writePng("large.png", 960, 480);
        ImagePO po = stored("large.png", Files.size(source));
        when(imageMapper.selectById(po.getId())).thenReturn(po);

        ImageService.ImageFile first = service.thumbnail(po.getId());

        BufferedImage thumbnail = ImageIO.read(first.path().toFile());
        assertEquals(480, thumbnail.getWidth());
        assertEquals(240, thumbnail.getHeight());
        assertEquals(MediaType.IMAGE_PNG_VALUE, first.contentType());
        assertTrue(first.path().startsWith(tempDirectory.resolve("thumbnails")));

        // 缩略图已经落盘：原文件变了也不会在请求里重新生成，要等下一次同步清掉旧缓存
        writePng("large.png", 960, 960);
        assertEquals(first.path(), service.thumbnail(po.getId()).path());
    }

    @Test
    void thumbnailOfJpegSourcesIsStoredAsJpeg() throws Exception {
        Path source = images.resolve("photo.jpg");
        ImageIO.write(new BufferedImage(640, 640, BufferedImage.TYPE_INT_RGB), "jpg", source.toFile());
        ImagePO po = stored("photo.jpg", Files.size(source));
        when(imageMapper.selectById(po.getId())).thenReturn(po);

        ImageService.ImageFile file = service.thumbnail(po.getId());

        assertEquals(MediaType.IMAGE_JPEG_VALUE, file.contentType());
        assertTrue(file.path().getFileName().toString().endsWith(".jpg"));
        assertEquals(480, ImageIO.read(file.path().toFile()).getWidth());
    }

    @Test
    void thumbnailFallsBackToTheOriginalWhenItCannotBeDecoded() throws Exception {
        Path svg = Files.writeString(images.resolve("logo.svg"), "<svg xmlns=\"http://www.w3.org/2000/svg\"/>");
        ImagePO svgPo = stored("logo.svg", Files.size(svg));
        when(imageMapper.selectById(svgPo.getId())).thenReturn(svgPo);
        Path broken = Files.writeString(images.resolve("broken.png"), "not a png");
        ImagePO brokenPo = stored("broken.png", Files.size(broken));
        when(imageMapper.selectById(brokenPo.getId())).thenReturn(brokenPo);

        assertEquals(svg, service.thumbnail(svgPo.getId()).path());
        assertEquals("image/svg+xml", service.thumbnail(svgPo.getId()).contentType());
        assertEquals(broken, service.thumbnail(brokenPo.getId()).path());
        assertEquals(MediaType.IMAGE_PNG_VALUE, service.thumbnail(brokenPo.getId()).contentType());
    }

    @Test
    void contentRefusesAnythingThatIsNotAStoredFileInsideTheImageDirectory() throws Exception {
        Path secret = Files.writeString(tempDirectory.resolve("secret.png"), "secret");

        assertNotFound(() -> service.content("not-a-uuid"));
        assertNotFound(() -> service.content(stored("missing.png", 1L).getId()));

        // relative_path 里夹带 .. 时，不能读到图片目录之外的文件
        ImagePO escape = stored("../secret.png", Files.size(secret));
        when(imageMapper.selectById(escape.getId())).thenReturn(escape);
        assertNotFound(() -> service.content(escape.getId()));
        assertNotFound(() -> service.thumbnail(escape.getId()));
    }

    private Path writePng(String name, int width, int height) throws Exception {
        Path file = images.resolve(name);
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
        return file;
    }

    /** 与服务端相同的规则：id 由相对路径算出 */
    private static ImagePO stored(String relativePath, long size) {
        ImagePO po = new ImagePO();
        po.setId(UUID.nameUUIDFromBytes(relativePath.getBytes(StandardCharsets.UTF_8)).toString());
        po.setName(relativePath);
        po.setRelativePath(relativePath);
        po.setFileSize(size);
        return po;
    }

    /** 测试用的同步执行器：默认在当前线程里立即执行；调用 defer() 后先把任务攒着，等 runPending() 再执行 */
    private static final class SyncExecutor extends AbstractExecutorService {
        private final List<Runnable> pending = new ArrayList<>();
        private boolean deferred;
        private boolean shutdown;

        void defer() {
            deferred = true;
        }

        void runPending() {
            deferred = false;
            List<Runnable> tasks = new ArrayList<>(pending);
            pending.clear();
            tasks.forEach(Runnable::run);
        }

        @Override
        public void execute(Runnable command) {
            if (deferred) {
                pending.add(command);
            } else {
                command.run();
            }
        }

        @Override
        public void shutdown() {
            shutdown = true;
        }

        @Override
        public List<Runnable> shutdownNow() {
            shutdown = true;
            return List.of();
        }

        @Override
        public boolean isShutdown() {
            return shutdown;
        }

        @Override
        public boolean isTerminated() {
            return shutdown;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return true;
        }
    }

    private static void assertNotFound(Executable call) {
        assertEquals(BusinessException.Kind.NOT_FOUND,
                assertThrows(BusinessException.class, call).kind());
    }
}
