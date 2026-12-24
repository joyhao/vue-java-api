package com.joykit.modular.image.service;

import com.joykit.modular.image.vo.ImageSyncVO;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

/**
 * 图片同步的状态：保存最近一次同步的进展，供页面在同步进行期间定时查询。
 * <p>
 * 状态只保存在当前这个实例的内存里，多实例部署时页面必须查询发起同步的那个实例。
 */
@Component
public class ImageSyncStatus {
    /** 一次同步的结局：进行中、已完成、失败 */
    public enum Status { RUNNING, DONE, FAILED }

    /** 最近一次同步的状态；result 和 message 只在对应的结局下有值 */
    public record Event(UUID id, Status status, ImageSyncVO result, String message) {
        public static Event running(UUID id) {
            return new Event(id, Status.RUNNING, null, null);
        }

        public static Event done(UUID id, ImageSyncVO result) {
            return new Event(id, Status.DONE, result, null);
        }

        public static Event failed(UUID id, String message) {
            return new Event(id, Status.FAILED, null, message);
        }
    }

    private final AtomicReference<Event> last = new AtomicReference<>();

    /** 最近一次同步的状态；这个实例启动后还没有同步过时为 null */
    public Event current() {
        return last.get();
    }

    /** 记录一次状态变化 */
    public void update(Event event) {
        last.set(event);
    }
}
