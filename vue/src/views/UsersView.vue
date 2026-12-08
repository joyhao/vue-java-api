<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { getErrorMessage as messageOf } from '@/api/errors'
import { SUPER_ADMIN_ROLE, hasPermission, isSuperAdmin } from '@/api/auth-state'
import { PERMISSION } from '@/constants/permissions'
import { usePagedList } from '@/composables/usePagedList'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import type { Role } from '@/api/roles'
import { getAllRoles } from '@/api/roles'
import {
  assignUserRoles,
  createUser,
  updateUser,
  deleteUser,
  deleteUsers,
  deleteAllUsers,
  getUsers,
  getUserRoles,
  type User,
  type UserInput,
} from '@/api/users'

// 按钮按权限显示。只影响展示：后端对每个接口都会再校验一次。
const can = {
  create: hasPermission(PERMISSION.USER_CREATE),
  update: hasPermission(PERMISSION.USER_UPDATE),
  delete: hasPermission(PERMISSION.USER_DELETE),
  assign: hasPermission(PERMISSION.USER_ASSIGN),
}

const keyword = ref('')
const query = reactive({ pageNumber: 1, pageSize: 20, keyword: '' })
const {
  rows: users,
  total,
  loading,
  error,
  load,
  reload,
  changePage,
  resizePage,
} = usePagedList<User>((params, withCount) => getUsers({ ...params, withCount }), query)
const selected = ref<User[]>([])
const saving = ref(false)
const deleting = ref(false)
const busy = computed(() => loading.value || deleting.value || saving.value)

function search() {
  query.keyword = keyword.value.trim()
  void reload()
}

// ==================== 角色列 ====================
/** 当前页每个用户的角色：用户 ID → 角色。单页最多 100 个用户，各查一次走主键，失败时显示 — */
const rolesByUser = ref<Record<string, Role[]>>({})

async function loadRoles() {
  const page = users.value
  const results = await Promise.allSettled(page.map((user) => getUserRoles(user.id)))
  // 翻页后旧页的结果直接丢弃
  if (page !== users.value) return
  const next: Record<string, Role[]> = {}
  page.forEach((user, index) => {
    const result = results[index]
    if (result.status === 'fulfilled') next[user.id] = result.value
  })
  rolesByUser.value = next
}

// ==================== 新增 / 编辑 ====================
const dialogVisible = ref(false)
const editingId = ref<string | null>(null)
const formRef = ref<FormInstance>()
/** 表单比“资料”多两个字段：登录账号和初始密码，只在新增时使用 */
interface UserForm extends UserInput {
  account: string
  password: string
}
const emptyForm = (): UserForm => ({
  account: '',
  password: '',
  name: '',
  avatarUrl: null,
  email: null,
  phone: null,
  status: 1,
})
const form = reactive<UserForm>(emptyForm())
const creating = computed(() => editingId.value === null)
// 与自助注册相同的规则（后端 AuthConstants.ACCOUNT_PATTERN）
const rules: FormRules = {
  account: [
    { required: true, message: '请输入登录账号', trigger: 'blur' },
    {
      pattern: /^[A-Za-z][A-Za-z0-9_]{3,31}$/,
      message: '账号须以字母开头，由4至32位字母、数字或下划线组成',
      trigger: 'blur',
    },
  ],
  password: [
    { required: true, message: '请输入初始密码', trigger: 'blur' },
    { min: 8, max: 128, message: '密码长度须为 8 到 128 位', trigger: 'blur' },
  ],
  name: [
    { required: true, whitespace: true, message: '请输入姓名', trigger: 'blur' },
    { max: 255, message: '姓名最多 255 字', trigger: 'blur' },
  ],
  email: [{ type: 'email', message: '请输入正确的邮箱', trigger: 'blur' }],
  phone: [{ pattern: /^\+?[0-9()\-\s]{3,32}$/, message: '请输入有效的联系电话', trigger: 'blur' }],
  avatarUrl: [
    { pattern: /^https?:\/\/\S+$/i, message: '请输入 HTTP 或 HTTPS 地址', trigger: 'blur' },
  ],
}

function openEditor(user?: User) {
  editingId.value = user?.id ?? null
  Object.assign(
    form,
    user
      ? {
          // 编辑时账号只做展示：创建后不可修改，密码不回显
          account: user.account,
          password: '',
          name: user.name,
          avatarUrl: user.avatarUrl,
          email: user.email,
          phone: user.phone,
          status: user.status,
        }
      : emptyForm(),
  )
  dialogVisible.value = true
}

async function save() {
  // 编辑时不渲染账号和密码两项，validate() 只校验表单里实际出现的字段
  if (!(await formRef.value?.validate().catch(() => false))) return
  const account = form.account.trim()
  saving.value = true
  try {
    const input: UserInput = {
      name: form.name.trim(),
      avatarUrl: form.avatarUrl?.trim() || null,
      email: form.email?.trim() || null,
      phone: form.phone?.trim() || null,
      status: form.status,
    }
    if (editingId.value) await updateUser(editingId.value, input)
    else await createUser({ ...input, account, password: form.password })
    ElMessage.success(editingId.value ? '用户已更新' : `用户已新增，可以用账号 ${account} 登录`)
    dialogVisible.value = false
    await refresh()
  } catch (exception) {
    ElMessage.error(messageOf(exception))
  } finally {
    saving.value = false
  }
}

async function removeUsers(user?: User) {
  const ids = user ? [user.id] : selected.value.map((item) => item.id)
  if (!ids.length) return
  try {
    await ElMessageBox.confirm(
      user
        ? `确定删除用户“${user.name}”吗？此操作不可恢复。`
        : `确定删除选中的 ${ids.length} 个用户吗？此操作不可恢复。`,
      '删除用户',
      { type: 'warning', confirmButtonText: '确定删除', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  deleting.value = true
  try {
    const result = user ? await deleteUser(user.id) : await deleteUsers(ids)
    ElMessage.success(`已删除 ${result.deletedCount} 个用户`)
    await refresh()
  } catch (exception) {
    ElMessage.error(messageOf(exception))
  } finally {
    deleting.value = false
  }
}

async function removeAll() {
  let confirmation: string
  try {
    const result = await ElMessageBox.prompt(
      '将永久删除数据库中的全部用户，不受搜索条件限制。请输入“删除全部用户”确认。',
      '危险操作：删除全部用户',
      {
        type: 'warning',
        inputPattern: /^删除全部用户$/,
        inputErrorMessage: '请输入“删除全部用户”',
        confirmButtonText: '永久删除',
        cancelButtonText: '取消',
        closeOnClickModal: false,
      },
    )
    confirmation = result.value
  } catch {
    return
  }
  deleting.value = true
  try {
    const result = await deleteAllUsers(confirmation)
    ElMessage.success(`已删除 ${result.deletedCount} 个用户`)
    await refresh()
  } catch (exception) {
    ElMessage.error(messageOf(exception))
  } finally {
    deleting.value = false
  }
}

// ==================== 分配角色 ====================
const assignVisible = ref(false)
const assignLoading = ref(false)
const assignSaving = ref(false)
const assigning = ref<User | null>(null)
const allRoles = ref<Role[]>([])
const checked = ref<string[]>([])

async function openAssign(user: User) {
  assigning.value = user
  checked.value = []
  assignVisible.value = true
  assignLoading.value = true
  try {
    const [all, current] = await Promise.all([getAllRoles(), getUserRoles(user.id)])
    allRoles.value = [...all].sort((a, b) => a.code.localeCompare(b.code))
    checked.value = current.map((role) => role.id)
  } catch (exception) {
    assignVisible.value = false
    ElMessage.error(messageOf(exception))
  } finally {
    assignLoading.value = false
  }
}

async function saveAssign() {
  if (!assigning.value) return
  assignSaving.value = true
  try {
    // 提交的是完整列表而不是增量
    await assignUserRoles(assigning.value.id, checked.value)
    // 角色写在访问令牌里：后端已吊销这个用户的会话，他需要重新登录才能拿到新角色
    ElMessage.success(`“${assigning.value.name}”的角色已更新，该用户需要重新登录`)
    assignVisible.value = false
    await refresh()
  } catch (exception) {
    ElMessage.error(messageOf(exception))
  } finally {
    assignSaving.value = false
  }
}

async function refresh() {
  await load()
  await loadRoles()
}
/** 翻页后再取新页用户的角色，否则拿到的是上一页的 */
async function changePageWithRoles() {
  await changePage()
  await loadRoles()
}
async function resizePageWithRoles() {
  await resizePage()
  await loadRoles()
}
function formatDate(value: string) {
  return new Date(value).toLocaleString('zh-CN', { hour12: false })
}
onMounted(() => void refresh())
</script>

<template>
  <main class="management-page">
    <header class="page-header">
      <div>
        <RouterLink to="/" class="back-link">← 返回工作台</RouterLink>
        <h1>用户管理</h1>
        <p>统一维护用户资料、状态与角色</p>
      </div>
      <el-button v-if="can.create" type="primary" :disabled="busy" @click="openEditor()"
        >新增用户</el-button
      >
    </header>
    <section class="panel">
      <div class="toolbar">
        <el-input
          v-model="keyword"
          placeholder="搜索姓名、邮箱或电话"
          clearable
          maxlength="100"
          :disabled="busy"
          @keyup.enter="search"
          @clear="search"
        />
        <el-button :disabled="busy" @click="search">查询</el-button>
        <el-button :disabled="busy" @click="refresh">刷新</el-button>
        <div class="toolbar__spacer" />
        <span class="selection">已选 {{ selected.length }} 项</span>
        <el-button
          v-if="can.delete"
          type="danger"
          plain
          :disabled="busy || !selected.length"
          @click="removeUsers()"
          >批量删除</el-button
        >
        <el-button
          v-if="can.delete"
          type="danger"
          text
          :disabled="busy || !!error"
          @click="removeAll"
          >删除全部</el-button
        >
      </div>
      <el-alert
        v-if="error"
        :title="error"
        type="error"
        show-icon
        :closable="false"
        class="error-alert"
      />
      <div class="table-container">
        <el-table
          v-loading="loading || deleting"
          height="100%"
          :data="users"
          row-key="id"
          empty-text="暂无用户，请新增用户或调整查询条件"
          @selection-change="(rows: User[]) => (selected = rows)"
        >
          <el-table-column type="selection" width="48" />
          <el-table-column prop="id" label="ID" width="100" />
          <el-table-column label="登录账号" min-width="150" show-overflow-tooltip>
            <template #default="{ row }">
              <span v-if="row.account" class="code-text">{{ row.account }}</span>
              <span v-else class="secondary-text">未设置</span>
            </template>
          </el-table-column>
          <el-table-column label="用户" min-width="180">
            <template #default="{ row }">
              <div class="name-cell">
                <el-avatar :size="36" :src="row.avatarUrl || undefined">{{
                  row.name.slice(0, 1)
                }}</el-avatar>
                <strong>{{ row.name }}</strong>
              </div>
            </template>
          </el-table-column>
          <el-table-column prop="email" label="邮箱" min-width="200" show-overflow-tooltip>
            <template #default="{ row }">{{ row.email || '—' }}</template>
          </el-table-column>
          <el-table-column prop="phone" label="联系电话" min-width="150">
            <template #default="{ row }">{{ row.phone || '—' }}</template>
          </el-table-column>
          <el-table-column label="角色" min-width="220">
            <template #default="{ row }">
              <template v-if="rolesByUser[row.id]?.length">
                <el-tag
                  v-for="role in rolesByUser[row.id]"
                  :key="role.id"
                  :type="role.status === 1 ? 'primary' : 'info'"
                  size="small"
                  class="role-tag"
                  >{{ role.name }}</el-tag
                >
              </template>
              <span v-else-if="rolesByUser[row.id]" class="secondary-text">未分配</span>
              <span v-else class="secondary-text">—</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="90">
            <template #default="{ row }">
              <el-tag :type="row.status === 1 ? 'success' : 'info'">{{
                row.status === 1 ? '正常' : '禁用'
              }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="创建时间" min-width="185">
            <template #default="{ row }">{{ formatDate(row.createdAt) }}</template>
          </el-table-column>
          <!-- @vue-generic {User} -->
          <el-table-column
            v-if="can.update || can.assign || can.delete"
            label="操作"
            width="220"
            fixed="right"
          >
            <template #default="{ row }">
              <div class="row-actions">
                <el-button
                  v-if="can.assign"
                  link
                  type="primary"
                  :disabled="busy"
                  @click="openAssign(row)"
                  >分配角色</el-button
                >
                <el-button
                  v-if="can.update"
                  link
                  type="primary"
                  :disabled="busy"
                  @click="openEditor(row)"
                  >编辑</el-button
                >
                <el-button
                  v-if="can.delete"
                  link
                  type="danger"
                  :disabled="busy"
                  @click="removeUsers(row)"
                  >删除</el-button
                >
              </div>
            </template>
          </el-table-column>
        </el-table>
      </div>
      <div class="pagination">
        <el-pagination
          v-model:current-page="query.pageNumber"
          v-model:page-size="query.pageSize"
          :total="total"
          :page-sizes="[10, 20, 50, 100]"
          :disabled="busy"
          layout="total, sizes, prev, pager, next"
          background
          @current-change="changePageWithRoles"
          @size-change="resizePageWithRoles"
        />
      </div>
    </section>

    <el-dialog
      v-model="dialogVisible"
      :title="editingId ? '编辑用户' : '新增用户'"
      width="min(520px, 94vw)"
      :close-on-click-modal="false"
      :close-on-press-escape="!saving"
      :show-close="!saving"
      destroy-on-close
      @opened="formRef?.clearValidate()"
    >
      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        label-position="top"
        :disabled="saving"
        @submit.prevent="save"
      >
        <el-form-item v-if="creating" label="登录账号" prop="account">
          <el-input
            v-model="form.account"
            maxlength="32"
            autocomplete="off"
            placeholder="字母开头，4至32位字母、数字或下划线"
          />
          <p class="form-hint">
            与自助注册的账号规则相同，忽略大小写后不能重复；创建后不可修改，用它在登录页登录
          </p>
        </el-form-item>
        <el-form-item v-if="creating" label="初始密码" prop="password">
          <el-input
            v-model="form.password"
            type="password"
            show-password
            maxlength="128"
            autocomplete="new-password"
            placeholder="8 到 128 位，请通过安全渠道交给用户"
          />
        </el-form-item>
        <el-form-item v-else label="登录账号">
          <el-input :model-value="form.account" disabled />
          <p class="form-hint">账号创建后不可修改</p>
        </el-form-item>
        <el-form-item label="姓名" prop="name">
          <el-input
            v-model="form.name"
            maxlength="255"
            show-word-limit
            placeholder="请输入姓名或昵称"
          />
        </el-form-item>
        <el-form-item label="邮箱" prop="email">
          <el-input v-model="form.email" maxlength="254" placeholder="选填" />
        </el-form-item>
        <el-form-item label="联系电话" prop="phone">
          <el-input
            v-model="form.phone"
            maxlength="32"
            placeholder="选填，填写时不可与其他用户重复"
          />
        </el-form-item>
        <el-form-item label="头像地址" prop="avatarUrl">
          <el-input
            v-model="form.avatarUrl"
            maxlength="2048"
            placeholder="选填，HTTP 或 HTTPS 地址"
          />
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="form.status">
            <el-radio :value="1">正常</el-radio>
            <el-radio :value="0">禁用</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="saving" @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="assignVisible"
      :title="`分配角色${assigning ? ` · ${assigning.name}` : ''}`"
      width="min(520px, 94vw)"
      :close-on-click-modal="false"
      :close-on-press-escape="!assignSaving"
      :show-close="!assignSaving"
    >
      <div v-loading="assignLoading" class="picker">
        <div class="picker__toolbar">
          <span class="selection">已选 {{ checked.length }} / {{ allRoles.length }}</span>
        </div>
        <div class="picker__body">
          <el-checkbox-group v-model="checked">
            <el-checkbox
              v-for="role in allRoles"
              :key="role.id"
              :value="role.id"
              :disabled="role.code === SUPER_ADMIN_ROLE && !isSuperAdmin()"
              :title="
                role.code === SUPER_ADMIN_ROLE && !isSuperAdmin()
                  ? '只有超级管理员才能分配这个角色'
                  : ''
              "
              class="picker__item"
            >
              <strong>{{ role.name }}</strong>
              <span class="code-text">{{ role.code }}</span>
              <el-tag v-if="role.code === SUPER_ADMIN_ROLE" type="danger" size="small"
                >拥有全部权限</el-tag
              >
              <el-tag v-else-if="role.status !== 1" type="info" size="small">已停用</el-tag>
            </el-checkbox>
          </el-checkbox-group>
          <p v-if="!assignLoading && !allRoles.length" class="picker__empty">
            还没有任何角色，请先在“角色管理”里创建
          </p>
        </div>
      </div>
      <p class="form-hint picker__hint">
        保存后该用户在所有设备上的登录会失效，重新登录后按新角色获得权限。
      </p>
      <template #footer>
        <el-button :disabled="assignSaving" @click="assignVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="assignSaving"
          :disabled="assignLoading"
          @click="saveAssign"
          >保存</el-button
        >
      </template>
    </el-dialog>
  </main>
</template>
