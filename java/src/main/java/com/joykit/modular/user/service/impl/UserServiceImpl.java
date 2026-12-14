package com.joykit.modular.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.joykit.common.constants.UserConstants;
import com.joykit.common.exception.BusinessException;
import com.joykit.modular.auth.mapper.UserAccountMapper;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.auth.service.PasswordHasher;
import com.joykit.modular.role.vo.RoleVO;
import com.joykit.common.result.PageResult;
import com.joykit.common.result.Result;
import com.joykit.common.util.Utils;
import com.joykit.modular.user.vo.UserDeleteVO;
import com.joykit.modular.user.dto.UserCreateDTO;
import com.joykit.modular.user.dto.UserQueryDTO;
import com.joykit.modular.user.dto.UserSaveDTO;
import com.joykit.modular.user.mapper.UserMapper;
import com.joykit.modular.user.mapping.UserMapping;
import com.joykit.modular.user.po.UserPO;
import com.joykit.modular.user.service.UserRoleService;
import com.joykit.modular.user.service.UserService;
import com.joykit.modular.user.vo.UserVO;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {
    private final UserMapper userMapper;
    private final UserAccountMapper userAccountMapper;
    private final UserMapping userMapping;
    private final AuthService auth;
    private final UserRoleService userRoleService;
    private final TransactionTemplate transaction;
    private static final int DELETE_ALL_BATCH_SIZE = UserConstants.DELETE_ALL_BATCH_SIZE;
    private static final int MAX_PAGE_INDEX = UserConstants.MAX_PAGE_INDEX;
    private static final int TRIGRAM_MIN_CHARS = UserConstants.TRIGRAM_MIN_CHARS;
    private static final int SHORT_KEYWORD_TIMEOUT_MS = UserConstants.SHORT_KEYWORD_TIMEOUT_MS;

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Result<PageResult<UserVO>> findPage(UserQueryDTO dto) {
        int pageSize = dto.getPageSize();
        int pageIndex = dto.getPageIndex();
        String keyword = dto.getKeyword() == null ? "" : dto.getKeyword();
        boolean hasKeyword = StringUtils.hasText(keyword);
        // trigram 索引至少要 3 个字符才拆得出三元组；更短的关键词只能顺序扫描
        boolean indexed = keyword.codePointCount(0, keyword.length()) >= TRIGRAM_MIN_CHARS;
        // 传 true 或者不传（null）都统计总数，只有显式传 false 才跳过统计总记录数
        boolean withCount = dto.getWithCount() == null || dto.getWithCount();

        // 可展示的记录上限 = 最大页码 × 每页条数，给 total 封顶，避免前端生成过多页码
        long cap = (long) MAX_PAGE_INDEX * pageSize;

        // 跳过的行数
        long offset = (long) (dto.getPageIndex() - 1) * pageSize;


        List<UserPO> records;

        Long total = null;


        if (hasKeyword && indexed) {
            String pattern = Utils.contains(keyword);
            records = userMapper.searchByKeyword(pattern, offset, pageSize);
            if (withCount) {
                total = Math.min(userMapper.countKeywordMatches(pattern, cap + 1), cap);
            }


        } else if (hasKeyword) {
            // 动态设置当前事务的语句超时时间，防止拖垮数据库
            userMapper.setStatementTimeout(SHORT_KEYWORD_TIMEOUT_MS);
            String pattern = Utils.contains(keyword);
            LambdaQueryWrapper<UserPO> query = new LambdaQueryWrapper<>();
            query.and(condition -> condition
                    .apply("name ILIKE {0} ESCAPE '!'", pattern)
                    .or().apply("email ILIKE {0} ESCAPE '!'", pattern)
                    .or().apply("phone ILIKE {0} ESCAPE '!'", pattern));
            query.orderByDesc(UserPO::getId);

            Page<UserPO> page;

            try {
                Page<UserPO> p = new Page<>(pageIndex, pageSize, false);
                page = userMapper.selectPage(p, query);
            } catch (DataAccessException exception) {
                if (!Utils.isStatementTimeout(exception)) throw exception;
                throw new BusinessException(
                        BusinessException.Kind.VALIDATION,
                        "没有在限定时间内搜完，请输入更完整的关键词"
                );
            }

            records = page.getRecords();
            if (withCount) {
                // 已跳过的行数 + 当前页行数；当前页满时额外 +1，提示前端可能还有下一页
                total = offset + records.size() + (records.size() == pageSize ? 1 : 0);
            }

        } else {
            // 固定用按实际参数生成的定制计划。通用计划不知道 OFFSET 的值，会改成
            // “全表扫描 + 哈希连接”，同一语句从 160ms 退化到 10 秒以上
            userMapper.setLocal("plan_cache_mode", "force_custom_plan");
            records = userMapper.pageByOffset(offset, pageSize);
            if (withCount) total = estimatedTotal(pageSize);
        }
        List<UserVO> users = userMapping.poToVo(records);

        Map<Long, List<RoleVO>> roles = userRoleService.findRolesByUserIds(
                users.stream().map(UserVO::getId).toList());

        users.forEach(user -> user.setRoles(
                user.getId() == null ? List.of() : roles.getOrDefault(user.getId(), List.of())));

        return Result.success(new PageResult<>(total, users));
    }

    /**
     * 无关键字时的总数：统计信息估算（纳秒级），估算不可用时退回精确计数。
     * 展示上限封顶：超过页码上限之外的总数对翻页没有意义，
     * 不封顶的话前端会生成点了就 400 的页码按钮。
     */
    private Long estimatedTotal(int pageSize) {
        long estimate = userMapper.estimateTotal();
        if (estimate < 0) return userMapper.selectCount(new LambdaQueryWrapper<>());
        return Math.min(estimate, (long) MAX_PAGE_INDEX * pageSize);
    }

    @Override
    @Transactional(readOnly = true)
    public Result<UserVO> findById(long id) {
        return Result.success(userMapping.poToVo(requireUser(id)));
    }

    /**
     * 不要给这个方法加 @Transactional：密码哈希要跑几十万次迭代，而事务一开始就占着数据库连接，
     * 放在事务里的话几个并发新建请求就能把连接池占满。哈希在事务外算好，只有两条写入在事务里。
     */
    @Override
    public Result<UserVO> create(UserCreateDTO dto) {
        requirePhoneAvailable(dto.getPhone(), null);
        String accountKey = UserAccountMapper.key(dto.getAccount());

        // 先查一次给出明确的原因；并发时两个请求都可能查到“不存在”，由映射表主键兜底（见 write）
        if (userAccountMapper.selectById(accountKey) != null) {
            throw new BusinessException(BusinessException.Kind.CONFLICT, "账号已存在");
        }

        UserPO po = userMapping.createToPo(dto);
        po.setPasswordHash(PasswordHasher.hash(dto.getPassword()));
        Instant now = Instant.now();
        po.setCreatedAt(now);
        po.setUpdatedAt(now);
        // 用户行和“账号 → 用户”的映射必须在同一个事务里：账号被别人抢先占用时，用户行一并回滚
        transaction.executeWithoutResult(status -> {
            write(() -> userMapper.insert(po));
            write(() -> userAccountMapper.occupy(po.getId(), accountKey));
        });
        return Result.success(userMapping.poToVo(requireUser(po.getId())));
    }

    @Override
    @Transactional
    public Result<UserVO> update(long id, UserSaveDTO dto) {
        validateId(id);
        requirePhoneAvailable(dto.getPhone(), id);
        UserPO po = userMapping.dtoToPo(dto);
        po.setId(id);
        po.setUpdatedAt(Instant.now());
        if (write(() -> userMapper.updateById(po)) == 0) throw notFound();
        // 停用用户后吊销其会话（删除同理，见下面的 delete / deleteBatch / deleteAll）。
        // 访问令牌的校验不读数据库，不会自己发现用户已经停用或被删除，
        // 不主动吊销的话，对方手里的访问令牌最长还能用 30 分钟。
        // 吊销放在数据库写入之后：Redis 不可用时异常冒出，事务回滚，数据库不变。
        if (dto.getStatus() == 0) auth.revokeSessions(id);
        return Result.success(userMapping.poToVo(requireUser(id)));
    }

    @Override
    @Transactional
    public Result<UserDeleteVO> delete(long id) {
        validateId(id);
        int count = write(() -> userMapper.deleteById(id));
        if (count == 0) throw notFound();
        auth.revokeSessions(id);
        return Result.success(new UserDeleteVO(count));
    }

    @Override
    @Transactional
    public Result<UserDeleteVO> deleteBatch(List<Long> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > 100) {
            throw new BusinessException(BusinessException.Kind.VALIDATION, "请选择 1 到 100 个用户");
        }
        ids.forEach(UserServiceImpl::validateId);
        List<Long> distinctIds = ids.stream().distinct().toList();
        var query = new LambdaQueryWrapper<UserPO>().in(UserPO::getId, distinctIds);
        int count = write(() -> userMapper.delete(query));
        distinctIds.forEach(auth::revokeSessions);
        return Result.success(new UserDeleteVO(count));
    }

    @Override
    public Result<UserDeleteVO> deleteAll(String confirmation) {
        if (!"删除全部用户".equals(confirmation)) {
            throw new BusinessException(BusinessException.Kind.VALIDATION, "请输入“删除全部用户”确认操作");
        }
        // 分批删除，每批各自提交：不要给这个方法加 @Transactional，否则会合并回一个大事务。
        // 中途失败时已删除的批次不会回滚，接口返回已删除的行数，可以重新执行。
        int deleted = 0;
        while (true) {
            // 这个方法没有事务，吊销必须放在删除前面：Redis 不可用时这里抛异常，这一批一行都不会被删。
            List<Long> ids = userMapper.firstIds(DELETE_ALL_BATCH_SIZE);
            if (ids.isEmpty()) break;
            ids.forEach(auth::revokeSessions);
            int count = userMapper.deleteChunk(ids);
            if (count == 0) break;
            deleted += count;
        }
        return Result.success(new UserDeleteVO(deleted));
    }

    /**
     * 表按 id 哈希分区后 phone 的全局唯一约束无法保留（唯一索引必须包含分区键），
     * 查重移到应用层；update 时排除自己。
     */
    private void requirePhoneAvailable(String phone, Long excludeId) {
        if (!StringUtils.hasText(phone)) return;
        var query = new LambdaQueryWrapper<UserPO>();
        query.eq(UserPO::getPhone, phone);
        if (excludeId != null) {
            query.ne(UserPO::getId, excludeId);
        }
        Long count = userMapper.selectCount(query);
        if (count != null && count > 0) {
            throw new BusinessException(BusinessException.Kind.CONFLICT, "联系电话已被其他用户使用");
        }
    }

    private UserPO requireUser(long id) {
        validateId(id);
        UserPO po = userMapper.selectById(id);
        if (po == null) throw notFound();
        return po;
    }

    private static void validateId(Long id) {
        if (id == null || id < 1) {
            throw new BusinessException(BusinessException.Kind.VALIDATION, "用户 ID 必须是正整数");
        }
    }

    private static BusinessException notFound() {
        return new BusinessException(BusinessException.Kind.NOT_FOUND, "用户不存在或已被删除");
    }

    /**
     * 数据库写入的统一包装：执行写操作并把约束冲突翻译成用户能看懂的业务异常。
     *
     * <p>需要这层包装的原因：create/update 里"先查重、再写入"之间存在并发空窗，
     * 两个请求可能同时通过查重，靠数据库约束兜底时抛出的是
     * {@code duplicate key value violates unique constraint "..."} 这类黑话，
     * 直接冒出去就是 500，所以在这里按约束名翻译成 409 业务提示。
     *
     * <p>异常分流：user 表按 id 哈希分区后唯一索引必须含分区键，表上只剩 phone
     * 的普通索引（查重已移到应用层的 requirePhoneAvailable）；全局唯一约束只有
     * user_account 的主键。因此撞键时按约束名二分：
     * user_account_pkey → 账号被并发抢注（"账号已存在"）；
     * 其它 → 目前只可能是 phone 唯一性兜底（"联系电话已被其他用户使用"）。
     * 若未来给 user 加新约束，这里要同步补分支。
     */
    private static <T> T write(Supplier<T> action) {
        try {
            return action.get();
        } catch (DuplicateKeyException exception) {
            // 账号的唯一性由 user_account 的主键保证；用户表按 id 分区后没有其它唯一约束，撞上的是别的
            String cause = exception.getMostSpecificCause().getMessage();
            throw cause != null && cause.contains("user_account_pkey")
                    ? accountTaken()
                    : new BusinessException(BusinessException.Kind.CONFLICT, "联系电话已被其他用户使用");
        } catch (DataIntegrityViolationException exception) {
            // 外键等非唯一性约束冲突（如删除时仍被引用），给一句笼统但明确的提示
            throw new BusinessException(BusinessException.Kind.CONFLICT, "数据存在约束或关联，无法完成此操作");
        }
    }

    private static BusinessException accountTaken() {
        return new BusinessException(BusinessException.Kind.CONFLICT, "账号已存在");
    }
}
