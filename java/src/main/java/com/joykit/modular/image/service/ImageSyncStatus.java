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

    private final AtomicReference<Event> last = new AtomicReference<>();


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

    /** 最近一次同步的状态；这个实例启动后还没有同步过时为 null */
    public Event current() {
        return last.get();
    }

    /** 记录一次状态变化 */
    public void update(Event event) {
        last.set(event);
    }

    /**
     * 写入某一次同步的结局，但只在它仍是最近一次同步时生效。
     * <p>
     * 解除“进行中”到写入结局之间，别人可能已经发起了新的同步；旧同步的结果不能盖掉新的“进行中”，
     * 否则页面会把已经结束的那次当成本次的结果，然后停止查询。
     */
    public void finish(UUID id, Event outcome) {
        last.updateAndGet(current -> current != null && current.id().equals(id) ? outcome : current);
    }
}
