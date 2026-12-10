package com.joykit.modular.user.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.joykit.common.exception.BusinessException;
import com.joykit.common.result.PageResult;
import com.joykit.modular.auth.mapper.UserAccountMapper;
import com.joykit.modular.auth.po.UserAccountPO;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.auth.service.PasswordHasher;
import com.joykit.modular.auth.service.impl.TestTransactions;
import com.joykit.modular.role.vo.RoleVO;
import com.joykit.modular.user.dto.UserCreateDTO;
import com.joykit.modular.user.dto.UserQueryDTO;
import com.joykit.modular.user.dto.UserSaveDTO;
import com.joykit.modular.user.mapper.UserMapper;
import com.joykit.modular.user.mapping.UserMapping;
import com.joykit.modular.user.po.UserPO;
import com.joykit.modular.user.service.UserRoleService;
import com.joykit.modular.user.service.impl.UserServiceImpl;
import com.joykit.modular.user.vo.UserVO;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

class UserServiceImplTest {
    private final UserMapper userMapper = mock(UserMapper.class);
    private final UserAccountMapper userAccountMapper = mock(UserAccountMapper.class);
    private final AuthService auth = mock(AuthService.class);
    private final UserRoleService userRoleService = mock(UserRoleService.class);
    private final TransactionTemplate transaction = spy(TestTransactions.local());
    private final UserServiceImpl service = new UserServiceImpl(
            userMapper, userAccountMapper, new UserMapping(), auth, userRoleService, transaction);
    private final AtomicReference<Page<UserPO>> requestedPage = new AtomicReference<>();

    @BeforeEach
    void echoRequestedPage() {
        when(userRoleService.findRolesByUserIds(any())).thenReturn(Map.of());
        when(userMapper.selectPage(any(), any())).thenAnswer(call -> {
            Page<UserPO> page = call.getArgument(0);
            requestedPage.set(page);
            UserPO user = new UserPO();
            user.setId(1L);
            page.setRecords(List.of(user));
            page.setTotal(1010007);
            return page;
        });
        when(userMapper.estimateTotal()).thenReturn(1010007L);
        when(userMapper.searchByKeyword(anyString(), anyLong(), anyInt()))
                .thenAnswer(call -> List.of(new UserPO()));
        UserPO listed = new UserPO();
        listed.setId(1L);
        when(userMapper.pageByOffset(anyLong(), anyInt())).thenAnswer(call -> List.of(listed));
    }

    @Test
    void countsTotalByDefault() {
        // 估算值低于展示上限（100000 页 x 10 条/页）时原样返回
        when(userMapper.estimateTotal()).thenReturn(999_999L);
        PageResult<?> result = service.findPage(new UserQueryDTO()).getData();

        assertEquals(999_999L, result.getTotal());
        // 总数由 estimateTotal 提供，取页走延迟关联，都不做精确 COUNT
        verify(userMapper, never()).selectPage(any(), any());
    }

    @Test
    void pageResultIncludesRolesForEachUser() {
        RoleVO role = new RoleVO();
        role.setId(100L);
        role.setCode("admin");
        role.setName("管理员");
        role.setStatus(1);
        when(userRoleService.findRolesByUserIds(any())).thenReturn(Map.of(1L, List.of(role)));

        PageResult<UserVO> result = service.findPage(new UserQueryDTO()).getData();

        assertEquals(List.of(role), result.getList().get(0).getRoles());
        verify(userRoleService).findRolesByUserIds(List.of(1L));
    }

    @Test
    void countsTotalWhenExplicitlyRequested() {
        UserQueryDTO dto = new UserQueryDTO();
        dto.setWithCount(true);
        when(userMapper.estimateTotal()).thenReturn(999_999L);

        assertEquals(999_999L, service.findPage(dto).getData().getTotal());
        verify(userMapper, never()).selectPage(any(), any());
    }

    @Test
    void keywordOfThreeOrMoreCharsUsesIndexedSearchAndExactCount() {
        UserQueryDTO dto = new UserQueryDTO();
        dto.setKeyword("王伟强");
        when(userMapper.countKeywordMatches(anyString(), anyLong())).thenReturn(42L);

        assertEquals(42L, service.findPage(dto).getData().getTotal());
        verify(userMapper).searchByKeyword(anyString(), eq(0L), eq(10));
    }

    @Test
    void keywordCountIsCappedAtPageLimit() {
        UserQueryDTO dto = new UserQueryDTO();
        dto.setKeyword("王伟强");
        dto.setPageSize(20);
        // 上亿行时高频词的总数只数到展示上限
        when(userMapper.countKeywordMatches(anyString(), anyLong())).thenReturn(2_000_001L);

        assertEquals(2_000_000L, service.findPage(dto).getData().getTotal());
    }

    @Test
    void shortKeywordSkipsFullTableCountAndReturnsLowerBound() {
        UserQueryDTO dto = new UserQueryDTO();
        dto.setKeyword("王");

        // 1~2 个字符用不上 trigram 索引：不数总数，只给“至少这么多条”的下界
        assertEquals(1L, service.findPage(dto).getData().getTotal());
        verify(userMapper, never()).countKeywordMatches(anyString(), anyLong());
        verify(userMapper, never()).searchByKeyword(anyString(), anyLong(), anyInt());
        verify(userMapper).setStatementTimeout(anyInt());
    }

    @Test
    void shortKeywordTimeoutIsReportedAsValidationError() {
        UserQueryDTO dto = new UserQueryDTO();
        dto.setKeyword("王");
        // 用 doThrow 打桩：when(...) 会先用 null 参数触发已有的 Answer
        org.mockito.Mockito.doThrow(new org.springframework.dao.QueryTimeoutException("canceling statement"))
                .when(userMapper).selectPage(any(), any());

        var failure = assertThrows(BusinessException.class, () -> service.findPage(dto));

        assertEquals(BusinessException.Kind.VALIDATION, failure.kind());
    }

    @Test
    void serverSideStatementTimeoutIsAlsoReportedAsValidationError() {
        UserQueryDTO dto = new UserQueryDTO();
        dto.setKeyword("王");
        // 服务端 statement_timeout 触发时是 SQLSTATE 57014，Spring 不会翻译成 QueryTimeoutException
        org.mockito.Mockito.doThrow(new org.mybatis.spring.MyBatisSystemException(
                        new java.sql.SQLException("canceling statement due to statement timeout", "57014")))
                .when(userMapper).selectPage(any(), any());

        var failure = assertThrows(BusinessException.class, () -> service.findPage(dto));

        assertEquals(BusinessException.Kind.VALIDATION, failure.kind());
    }

    @Test
    void otherDatabaseErrorsAreNotDisguisedAsTimeout() {
        UserQueryDTO dto = new UserQueryDTO();
        dto.setKeyword("王");
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("connection lost"))
                .when(userMapper).selectPage(any(), any());

        assertThrows(org.springframework.dao.DataAccessResourceFailureException.class, () -> service.findPage(dto));
    }

    @Test
    void estimatedTotalIsCappedToPageLimit() {
        UserQueryDTO dto = new UserQueryDTO();
        dto.setPageSize(10);
        when(userMapper.estimateTotal()).thenReturn(999_999_999L);

        // 展示上限 = 100000 页 x 每页 10 条，防止前端生成点了就 400 的页码
        assertEquals(1_000_000L, service.findPage(dto).getData().getTotal());
    }

    @Test
    void missingStatsFallBackToExactCount() {
        when(userMapper.estimateTotal()).thenReturn(-1L);
        when(userMapper.selectCount(any())).thenReturn(7L);

        assertEquals(7L, service.findPage(new UserQueryDTO()).getData().getTotal());
    }

    @Test
    void pageChangeCanSkipExpensiveCount() throws Exception {
        UserQueryDTO dto = new UserQueryDTO();
        dto.setPageIndex(2);
        dto.setWithCount(false);

        PageResult<?> result = service.findPage(dto).getData();

        assertNull(result.getTotal());
        assertTrue(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(result).contains("\"total\":null"));
        assertEquals(1, result.getList().size());
        // 第 2 页、每页 10 条 → 偏移 10 行，走延迟关联而不是 MyBatis-Plus 的 selectPage
        verify(userMapper).pageByOffset(10L, 10);
        // 通用计划会让这条语句退化成全表扫描，必须固定为定制计划
        verify(userMapper).setLocal("plan_cache_mode", "force_custom_plan");
        verify(userMapper, never()).selectPage(any(), any());
    }

    @Test
    void disablingAUserEndsTheirSessions() {
        when(userMapper.updateById(any(UserPO.class))).thenReturn(1);
        when(userMapper.selectById(7L)).thenReturn(new UserPO());
        UserSaveDTO dto = new UserSaveDTO();
        dto.setName("王伟强");
        dto.setStatus(0);

        service.update(7, dto);

        verify(auth).revokeSessions(7L);
    }

    @Test
    void keepingAUserEnabledLeavesTheirSessionsAlone() {
        when(userMapper.updateById(any(UserPO.class))).thenReturn(1);
        when(userMapper.selectById(7L)).thenReturn(new UserPO());
        UserSaveDTO dto = new UserSaveDTO();
        dto.setName("王伟强");
        dto.setStatus(1);

        service.update(7, dto);

        verify(auth, never()).revokeSessions(anyLong());
    }

    @Test
    void deletingAUserEndsTheirSession() {
        when(userMapper.deleteById(7L)).thenReturn(1);

        service.delete(7);

        verify(auth).revokeSessions(7L);
    }

    @Test
    void deletingAMissingUserTouchesNoSession() {
        var failure = assertThrows(BusinessException.class, () -> service.delete(7));

        assertEquals(BusinessException.Kind.NOT_FOUND, failure.kind());
        verify(auth, never()).revokeSessions(anyLong());
    }

    @Test
    void batchDeleteEndsSessionsOfEachDistinctUser() {
        when(userMapper.delete(any())).thenReturn(2);

        assertEquals(2, service.deleteBatch(List.of(7L, 8L, 7L)).getData().deletedCount());

        verify(auth).revokeSessions(7L);
        verify(auth).revokeSessions(8L);
    }

    @Test
    void deleteAllDeletesInBatchesUntilTableIsEmpty() {
        List<Long> firstBatch = LongStream.rangeClosed(1, 5000).boxed().toList();
        when(userMapper.firstIds(5000)).thenReturn(firstBatch, List.of(5001L, 5002L, 5003L), List.of());
        when(userMapper.deleteChunk(any())).thenAnswer(call -> ((List<?>) call.getArgument(0)).size());

        assertEquals(5003, service.deleteAll("删除全部用户").getData().deletedCount());

        // 表删空后再取一次 id 得到空列表才停：两次删除之前各取过一次，最后又取了一次
        verify(userMapper, times(3)).firstIds(5000);
        verify(userMapper, times(2)).deleteChunk(any());
        // 删了多少行，就吊销多少个用户的会话；吊销的正是被删的那批 id
        verify(auth, times(5003)).revokeSessions(anyLong());
        verify(auth).revokeSessions(1L);
        verify(auth).revokeSessions(5003L);
    }

    @Test
    void deleteAllRevokesSessionsBeforeDeleting() {
        when(userMapper.firstIds(5000)).thenReturn(List.of(7L, 8L), List.of());
        when(userMapper.deleteChunk(any())).thenReturn(2);
        org.mockito.Mockito.doThrow(new RedisConnectionFailureException("down")).when(auth).revokeSessions(8L);

        assertThrows(RedisConnectionFailureException.class, () -> service.deleteAll("删除全部用户"));

        // Redis 不可用：这一批一行都不能删，否则会出现“人已删除、会话还活着”
        verify(userMapper, never()).deleteChunk(any());
    }

    @Test
    void deleteAllStopsWhenNothingGetsDeleted() {
        // 取到了 id 却一行都删不掉：必须停下，不能无限循环
        when(userMapper.firstIds(5000)).thenReturn(List.of(7L));
        when(userMapper.deleteChunk(any())).thenReturn(0);

        assertEquals(0, service.deleteAll("删除全部用户").getData().deletedCount());

        verify(userMapper, times(1)).deleteChunk(any());
    }

    @Test
    void deleteAllRejectsWrongConfirmationBeforeDeletingAnything() {
        var failure = assertThrows(BusinessException.class, () -> service.deleteAll("删错了"));

        assertEquals(BusinessException.Kind.VALIDATION, failure.kind());
        verify(userMapper, never()).deleteChunk(any());
        verify(userMapper, never()).firstIds(anyInt());
        verify(auth, never()).revokeSessions(anyLong());
    }

    @Test
    void deleteAllMustNotRunInOneTransaction() throws Exception {
        // 每批各自提交才有效果；加上 @Transactional 会把所有批次合并回一个大事务。
        assertNull(UserServiceImpl.class.getMethod("deleteAll", String.class).getAnnotation(Transactional.class));
    }

    // ==================== 后台新建用户：和注册走同一套账号规则 ====================

    private static UserCreateDTO newAccount(String account) {
        UserCreateDTO dto = new UserCreateDTO();
        dto.setAccount(account);
        dto.setPassword("Passw0rd!");
        dto.setName("张三");
        dto.setStatus(1);
        return dto;
    }

    /** 让 insert 像数据库一样回填主键，并记下写入的那一行 */
    private AtomicReference<UserPO> captureInsert() {
        AtomicReference<UserPO> inserted = new AtomicReference<>();
        when(userMapper.insert(any(UserPO.class))).thenAnswer(call -> {
            UserPO po = call.getArgument(0);
            po.setId(7L);
            inserted.set(po);
            return 1;
        });
        when(userMapper.selectById(7L)).thenAnswer(call -> inserted.get());
        return inserted;
    }

    @Test
    void userCreatedByAnAdminCanLogInLikeARegisteredOne() {
        AtomicReference<UserPO> inserted = captureInsert();

        var result = service.create(newAccount("  ZhangSan "));

        // 登录靠两样东西：user.password_hash 和 user_account 里“小写账号 → 用户”的映射。两样都要写。
        assertTrue(PasswordHasher.matches("Passw0rd!", inserted.get().getPasswordHash()));
        assertEquals("ZhangSan", inserted.get().getAccount());
        verify(userAccountMapper).occupy(7L, "zhangsan");
        assertEquals("ZhangSan", result.getData().getAccount());
        // 新建的用户没有会话，不需要吊销
        verify(auth, never()).revokeSessions(anyLong());
    }

    @Test
    void passwordIsHashedOutsideTheTransaction() throws Exception {
        // 密码哈希要跑几十万次迭代。加上 @Transactional 会让它跑在一个已经占着数据库连接的事务里，
        // 几个并发新建请求就能把连接池占满。只有两条写入应该在事务回调里执行。
        assertNull(UserServiceImpl.class.getMethod("create", UserCreateDTO.class).getAnnotation(Transactional.class));

        captureInsert();
        List<String> statements = new java.util.ArrayList<>();
        when(userMapper.selectCount(any())).thenAnswer(call -> { statements.add("phone-check"); return 0L; });
        org.mockito.Mockito.doAnswer(call -> { statements.add("transaction"); return call.callRealMethod(); })
                .when(transaction).executeWithoutResult(any());
        UserCreateDTO dto = newAccount("zhangsan");
        dto.setPhone("13800000000");

        service.create(dto);

        // 电话查重和账号查重都在事务外完成，事务里只剩插入用户行和占用账号
        assertEquals(List.of("phone-check", "transaction"), statements);
        verify(transaction).executeWithoutResult(any());
    }

    @Test
    void existingAccountIsRejectedBeforeHashingOrWriting() {
        when(userAccountMapper.selectById("zhangsan")).thenReturn(new UserAccountPO());

        BusinessException failure = assertThrows(BusinessException.class,
                () -> service.create(newAccount("ZHANGSAN")));

        // 账号忽略大小写：ZhangSan、zhangsan、ZHANGSAN 是同一个账号
        assertEquals(BusinessException.Kind.CONFLICT, failure.kind());
        assertEquals("账号已存在", failure.getMessage());
        verify(userMapper, never()).insert(any(UserPO.class));
        verify(transaction, never()).executeWithoutResult(any());
    }

    @Test
    void accountTakenByAConcurrentRequestRollsBackWithAClearMessage() {
        captureInsert();
        // 两个管理员同时新建同一个账号：都通过了预先检查，后提交的撞上映射表主键
        when(userAccountMapper.occupy(7L, "zhangsan")).thenThrow(new DuplicateKeyException("duplicate",
                new java.sql.SQLException("重复键违反唯一约束「user_account_pkey」")));

        BusinessException failure = assertThrows(BusinessException.class,
                () -> service.create(newAccount("zhangsan")));

        assertEquals("账号已存在", failure.getMessage());
    }

    @Test
    void otherUniqueConflictsStillReportThePhone() {
        captureInsert();
        when(userAccountMapper.occupy(7L, "zhangsan")).thenThrow(new DuplicateKeyException("duplicate",
                new java.sql.SQLException("重复键违反唯一约束「user_phone_key\"")));

        assertEquals("联系电话已被其他用户使用",
                assertThrows(BusinessException.class, () -> service.create(newAccount("zhangsan"))).getMessage());
    }

    @Test
    void updatingAProfileNeverTouchesAccountOrPassword() {
        when(userMapper.updateById(any(UserPO.class))).thenReturn(1);
        when(userMapper.selectById(7L)).thenReturn(new UserPO());
        UserSaveDTO dto = new UserSaveDTO();
        dto.setName("张三");
        dto.setStatus(1);

        service.update(7, dto);

        // 修改资料用的 DTO 里没有账号和密码；映射出的行上这两个字段必须为空，才不会被写进 UPDATE
        var updated = org.mockito.ArgumentCaptor.forClass(UserPO.class);
        verify(userMapper).updateById(updated.capture());
        assertNull(updated.getValue().getAccount());
        assertNull(updated.getValue().getPasswordHash());
        verifyNoInteractions(userAccountMapper);
    }
}
