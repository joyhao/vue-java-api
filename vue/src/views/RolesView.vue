<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { getErrorMessage as messageOf } from '@/api/errors'
import { SUPER_ADMIN_ROLE, hasPermission } from '@/api/auth-state'
import { PERMISSION } from '@/constants/permissions'
import { usePagedList } from '@/composables/usePagedList'
import {
  ElMessage,
  ElMessageBox,
  type CheckboxValueType,
  type FormInstance,
  type FormRules,
} from 'element-plus'
import { getAllPermissions, type Permission } from '@/api/permissions'
import {
  assignRolePermissions,
  createRole,
  deleteRole,
  deleteRoles,
  getRolePermissions,
  getRoles,
  updateRole,
  type Role,
  type RoleQuery,
} from '@/api/roles'

// 按钮按权限显示。只影响展示：后端对每个接口都会再校验一次。
const can = {
  create: hasPermission(PERMISSION.ROLE_CREATE),
  update: hasPermission(PERMISSION.ROLE_UPDATE),
  delete: hasPermission(PERMISSION.ROLE_DELETE),
  assign: hasPermission(PERMISSION.ROLE_ASSIGN),
}

const keyword = ref('')
const query = reactive<RoleQuery>({ pageNumber: 1, pageSize: 20, keyword: '', status: undefined })
const {
  rows: roles,
  total,
  loading,
  error,
  load,
  reload,
  changePage,
  resizePage,
} = usePagedList<Role>(
  (params, withCount) => getRoles({ ...params, status: query.status, withCount }),
  query,
)
const selected = ref<Role[]>([])
const saving = ref(false)
const deleting = ref(false)
const busy = computed(() => loading.value || deleting.value || saving.value)

function search() {
  query.keyword = keyword.value.trim()
  void reload()
}

// ==================== 新增 / 编辑 ====================
const dialogVisible = ref(false)
const editing = ref<Role | null>(null)
const formRef = ref<FormInstance>()
const form = reactive({ code: '', name: '', description: '', status: 1 as 0 | 1 })
const rules: FormRules = {
  code: [
    { required: true, message: '请输入角色编码', trigger: 'blur' },
    {
      pattern: /^[a-z][a-z0-9_]*$/,
      message: '以小写字母开头，只能包含小写字母、数字和下划线',
      trigger: 'blur',
    },
    { max: 64, message: '角色编码最多 64 个字符', trigger: 'blur' },
  ],
  name: [
    { required: true, whitespace: true, message: '请输入角色名称', trigger: 'blur' },
    { max: 100, message: '角色名称最多 100 字', trigger: 'blur' },
  ],
  description: [{ max: 500, message: '角色描述最多 500 字', trigger: 'blur' }],
}

function openEditor(role?: Role) {
  editing.value = role ?? null
  Object.assign(
    form,
    role
      ? {
          code: role.code,
          name: role.name,
          description: role.description ?? '',
          status: role.status,
        }
      : { code: '', name: '', description: '', status: 1 },
  )
  dialogVisible.value = true
}

async function save() {
  if (!(await formRef.value?.validate().catch(() => false))) return
  saving.value = true
  try {
    const input = {
      name: form.name.trim(),
      description: form.description?.trim() || null,
      status: form.status,
    }
    if (editing.value) await updateRole(editing.value.id, input)
    else await createRole({ ...input, code: form.code.trim() })
    ElMessage.success(editing.value ? '角色已更新' : '角色已新增')
    dialogVisible.value = false
    await reload()
  } catch (exception) {
    ElMessage.error(messageOf(exception))
  } finally {
    saving.value = false
  }
}

async function removeRoles(role?: Role) {
  const targets = role ? [role] : selected.value
  if (!targets.length) return
  try {
    await ElMessageBox.confirm(
      role
        ? `确定删除角色“${role.name}”吗？此操作不可恢复。`
        : `确定删除选中的 ${targets.length} 个角色吗？此操作不可恢复。`,
      '删除角色',
      { type: 'warning', confirmButtonText: '确定删除', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  deleting.value = true
  try {
    const result = role
      ? await deleteRole(role.id)
      : await deleteRoles(targets.map((item) => item.id))
    ElMessage.success(`已删除 ${result.deletedCount} 个角色`)
    await reload()
  } catch (exception) {
    // 已分配给用户的角色后端会拒绝删除，并给出原因
    ElMessage.error(messageOf(exception))
  } finally {
    deleting.value = false
  }
}

// ==================== 分配权限 ====================
const MODULE_LABELS: Record<string, string> = {
  user: '用户',
  role: '角色',
  permission: '功能',
  video: '视频',
}
const assignVisible = ref(false)
const assignLoading = ref(false)
const assignSaving = ref(false)
const assigning = ref<Role | null>(null)
const allPermissions = ref<Permission[]>([])
const checked = ref<string[]>([])
const assignKeyword = ref('')

/** 超级管理员角色的权限固定是“全部”，界面只做展示 */
const fixed = computed(() => assigning.value?.code === SUPER_ADMIN_ROLE)
const filtered = computed(() => {
  const word = assignKeyword.value.trim().toLowerCase()
  if (!word) return allPermissions.value
  return allPermissions.value.filter(
    (item) => item.code.toLowerCase().includes(word) || item.name.includes(word),
  )
})
const groups = computed(() => {
  const byModule = new Map<string, Permission[]>()
  for (const item of filtered.value) {
    const module = item.code.split(':')[0]
    byModule.set(module, [...(byModule.get(module) ?? []), item])
  }
  return [...byModule].map(([module, items]) => ({
    module,
    label: MODULE_LABELS[module] ?? module,
    items,
    allChecked: items.every((item) => checked.value.includes(item.id)),
    someChecked: items.some((item) => checked.value.includes(item.id)),
  }))
})

async function openAssign(role: Role) {
  assigning.value = role
  assignKeyword.value = ''
  checked.value = []
  assignVisible.value = true
  assignLoading.value = true
  try {
    const [all, current] = await Promise.all([getAllPermissions(), getRolePermissions(role.id)])
    allPermissions.value = [...all].sort((a, b) => a.code.localeCompare(b.code))
    checked.value = current
  } catch (exception) {
    assignVisible.value = false
    ElMessage.error(messageOf(exception))
  } finally {
    assignLoading.value = false
  }
}

/** 一个模块整体勾选或取消；只影响当前筛选出来的项，其余保持不变 */
function toggleModule(items: Permission[], selectAll: boolean) {
  const ids = new Set(items.map((item) => item.id))
  const rest = checked.value.filter((id) => !ids.has(id))
  checked.value = selectAll ? [...rest, ...ids] : rest
}

async function saveAssign() {
  if (!assigning.value) return
  assignSaving.value = true
  try {
    // 提交的是完整列表而不是增量；保存后立即生效，相关用户不用重新登录
    // 只提交有效的功能 ID，分组组件混进来的其它值（例如 undefined）一律丢掉
    const permissionIds = checked.value.filter((id) => typeof id === 'string')
    await assignRolePermissions(assigning.value.id, permissionIds)
    ElMessage.success(`“${assigning.value.name}”的权限已更新并立即生效`)
    assignVisible.value = false
    await load()
  } catch (exception) {
    ElMessage.error(messageOf(exception))
  } finally {
    assignSaving.value = false
  }
}

function formatDate(value: string) {
  return new Date(value).toLocaleString('zh-CN', { hour12: false })
}
onMounted(() => void load())
</script>

<template>
  <main class="management-page">
    <header class="page-header">
      <div>
        <RouterLink to="/" class="back-link">← 返回工作台</RouterLink>
        <h1>角色管理</h1>
        <p>维护角色与状态，为角色分配功能权限</p>
      </div>
      <el-button v-if="can.create" type="primary" :disabled="busy" @click="openEditor()"
        >新增角色</el-button
      >
    </header>
    <section class="panel">
      <div class="toolbar">
        <el-input
          v-model="keyword"
          placeholder="搜索角色编码或名称"
          clearable
          maxlength="100"
          :disabled="busy"
          @keyup.enter="search"
          @clear="search"
        />
        <el-select
          v-model="query.status"
          placeholder="全部状态"
          clearable
          :disabled="busy"
          @change="reload()"
        >
          <el-option label="启用" :value="1" />
          <el-option label="停用" :value="0" />
        </el-select>
        <el-button :disabled="busy" @click="search">查询</el-button>
        <el-button :disabled="busy" @click="load()">刷新</el-button>
        <div class="toolbar__spacer" />
        <span class="selection">已选 {{ selected.length }} 项</span>
        <el-button
          v-if="can.delete"
          type="danger"
          plain
          :disabled="busy || !selected.length"
          @click="removeRoles()"
          >批量删除</el-button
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
          :data="roles"
          row-key="id"
          empty-text="暂无角色，请新增角色或调整查询条件"
          @selection-change="(rows: Role[]) => (selected = rows)"
        >
          <el-table-column type="selection" width="48" />
          <el-table-column prop="id" label="ID" width="170" />
          <el-table-column label="编码" min-width="170">
            <template #default="{ row }"
              ><span class="code-text">{{ row.code }}</span></template
            >
          </el-table-column>
          <el-table-column prop="name" label="角色名称" min-width="150" show-overflow-tooltip />
          <el-table-column prop="description" label="描述" min-width="220" show-overflow-tooltip>
            <template #default="{ row }">{{ row.description || '—' }}</template>
          </el-table-column>
          <el-table-column label="状态" width="90">
            <template #default="{ row }">
              <el-tag :type="row.status === 1 ? 'success' : 'info'">{{
                row.status === 1 ? '启用' : '停用'
              }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="更新时间" min-width="185">
            <template #default="{ row }">{{ formatDate(row.updatedAt) }}</template>
          </el-table-column>
          <!-- @vue-generic {Role} -->
          <el-table-column
            v-if="can.update || can.assign || can.delete"
            label="操作"
            width="230"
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
                  >分配权限</el-button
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
                  @click="removeRoles(row)"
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
          @current-change="changePage"
          @size-change="resizePage"
        />
      </div>
    </section>

    <el-dialog
      v-model="dialogVisible"
      :title="editing ? '编辑角色' : '新增角色'"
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
        <el-form-item label="角色编码" prop="code">
          <el-input
            v-model="form.code"
            maxlength="64"
            :disabled="!!editing"
            placeholder="例如 editor"
          />
          <p v-if="editing" class="form-hint">
            编码创建后不可修改：访问令牌和权限缓存都用它定位角色
          </p>
        </el-form-item>
        <el-form-item label="角色名称" prop="name">
          <el-input
            v-model="form.name"
            maxlength="100"
            show-word-limit
            placeholder="请输入角色名称"
          />
        </el-form-item>
        <el-form-item label="角色描述" prop="description">
          <el-input
            v-model="form.description"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            placeholder="选填"
          />
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="form.status">
            <el-radio :value="1">启用</el-radio>
            <el-radio :value="0">停用</el-radio>
          </el-radio-group>
          <p class="form-hint">停用后，拥有这个角色的用户立即失去它带来的全部权限</p>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="saving" @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="assignVisible"
      :title="`分配权限${assigning ? ` · ${assigning.name}` : ''}`"
      width="min(620px, 94vw)"
      :close-on-click-modal="false"
      :close-on-press-escape="!assignSaving"
      :show-close="!assignSaving"
    >
      <el-alert
        v-if="fixed"
        title="超级管理员角色拥有全部功能权限，不能修改，也不能通过这里裁剪"
        type="info"
        show-icon
        :closable="false"
      />
      <div v-loading="assignLoading" class="picker">
        <div class="picker__toolbar">
          <el-input v-model="assignKeyword" placeholder="搜索功能编码或名称" clearable />
          <span class="selection">已选 {{ checked.length }} / {{ allPermissions.length }}</span>
        </div>
        <div class="picker__body">
          <!-- 组头的全选框必须放在 el-checkbox-group 外面：在分组里时它的状态由“值是否在数组中”决定，
               绑定的 model-value 会被忽略，没有值的组头会被塞进已选列表 -->
          <div v-for="group in groups" :key="group.module" class="picker__group">
            <div class="picker__group-title">
              <el-checkbox
                :model-value="group.allChecked"
                :indeterminate="group.someChecked && !group.allChecked"
                :disabled="fixed"
                @change="(value: CheckboxValueType) => toggleModule(group.items, value === true)"
              >
                {{ group.label }}
              </el-checkbox>
              <span class="secondary-text">{{ group.items.length }} 项</span>
            </div>
            <el-checkbox-group v-model="checked" :disabled="fixed">
              <el-checkbox
                v-for="item in group.items"
                :key="item.id"
                :value="item.id"
                class="picker__item"
              >
                <strong>{{ item.name }}</strong>
                <span class="code-text">{{ item.code }}</span>
                <el-tag v-if="item.status !== 1" type="info" size="small">已停用</el-tag>
              </el-checkbox>
            </el-checkbox-group>
          </div>
          <p v-if="!assignLoading && !groups.length" class="picker__empty">没有匹配的功能</p>
        </div>
      </div>
      <template #footer>
        <el-button :disabled="assignSaving" @click="assignVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="assignSaving"
          :disabled="fixed || assignLoading"
          @click="saveAssign"
          >保存</el-button
        >
      </template>
    </el-dialog>
  </main>
</template>
