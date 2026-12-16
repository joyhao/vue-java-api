package com.joykit.common.exception;

import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;

/**
 * 数据库写入的异常翻译：把唯一约束、外键约束冲突翻译成 409 业务异常，调用方不必各写一份。
 */
public final class DatabaseWrites {
    private DatabaseWrites() {
    }

    /**
     * @param duplicateMessage 唯一约束冲突时返回给前端的消息
     * @param action           实际的写操作
     */
    public static <T> T write(String duplicateMessage, Supplier<T> action) {
        return write(exception -> duplicateMessage, action);
    }

    /**
     * @param duplicateMessageResolver 根据唯一约束异常解析返回给前端的消息
     * @param action                   实际的写操作
     */
    public static <T> T write(Function<DuplicateKeyException, String> duplicateMessageResolver,
            Supplier<T> action) {
        try {
            return action.get();
        } catch (DuplicateKeyException exception) {
            throw new BusinessException(
                    BusinessException.Kind.CONFLICT,
                    duplicateMessageResolver.apply(exception)
            );
        } catch (DataIntegrityViolationException exception) {
            throw new BusinessException(BusinessException.Kind.CONFLICT, "数据存在约束或关联，无法完成此操作");
        }
    }
}
