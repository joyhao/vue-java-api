<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { getErrorMessage as messageOf } from '@/api/errors'
import { hasPermission } from '@/api/auth-state'
import { PERMISSION } from '@/constants/permissions'
import { usePagedList } from '@/composables/usePagedList'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import {
  createPermission,
  deletePermission,
  deletePermissions,
  getPermissions,
  updatePermission,
  type Permission,
  type PermissionQuery,
} from '@/api/permissions'

// 按钮按权限显示。只影响展示：后端对每个接口都会再校验一次。
const can = {
  create: hasPermission(PERMISSION.PERMISSION_CREATE),
  update: hasPermission(PERMISSION.PERMISSION_UPDATE),
  delete: hasPermission(PERMISSION.PERMISSION_DELETE),
}

const keyword = ref('')
const query = reactive<PermissionQuery>({
  pageNumber: 1,
  pageSize: 20,
  keyword: '',
  status: undefined,
})
const {
  rows: permissions,
  total,
  loading,
  error,
  load,
  reload,
  changePage,
  resizePage,
} = usePagedList<Permission>(
  (params, withCount) => getPermissions({ ...params, status: query.status, withCount }),
  query,
)
const selected = ref<Permission[]>([])
const saving = ref(false)
const deleting = ref(false)
const busy = computed(() => loading.value || deleting.value || saving.value)

function search() {
  query.keyword = keyword.value.trim()
  void reload()
}

const dialogVisible = ref(false)
const editing = ref<Permission | null>(null)
const formRef = ref<FormInstance>()
const form = reactive({ code: '', name: '', description: '', status: 1 as 0 | 1 })
const rules: FormRules = {
  code: [
    { required: true, message: '请输入权限编码', trigger: 'blur' },
    {
      pattern: /^[a-z][a-z0-9_]*(:[a-z][a-z0-9_]*)*$/,
      message: '格式为“模块:动作”，只能包含小写字母、数字和下划线',
      trigger: 'blur',
    },
    { max: 128, message: '权限编码最多 128 个字符', trigger: 'blur' },
  ],
  name: [
    { required: true, whitespace: true, message: '请输入功能名称', trigger: 'blur' },
    { max: 100, message: '功能名称最多 100 字', trigger: 'blur' },
  ],
  description: [{ max: 500, message: '功能描述最多 500 字', trigger: 'blur' }],
}

function openEditor(permission?: Permission) {
  editing.value = permission ?? null
  Object.assign(
    form,
    permission
      ? {
          code: permission.code,
          name: permission.name,
          description: permission.description ?? '',
          status: permission.status,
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
    if (editing.value) await updatePermission(editing.value.id, input)
    else await createPermission({ ...input, code: form.code.trim() })
    ElMessage.success(editing.value ? '功能已更新' : '功能已新增')
    dialogVisible.value = false
    await reload()
  } catch (exception) {
    ElMessage.error(messageOf(exception))
  } finally {
    saving.value = false
  }
}

async function removePermissions(permission?: Permission) {
  const targets = permission ? [permission] : selected.value
  if (!targets.length) return
  try {
    await ElMessageBox.confirm(
      permission
        ? `确定删除功能“${permission.name}”吗？已分配给角色的功能无法删除。`
        : `确定删除选中的 ${targets.length} 个功能吗？已分配给角色的功能无法删除。`,
      '删除功能',
      { type: 'warning', confirmButtonText: '确定删除', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  deleting.value = true
  try {
    const result = permission
      ? await deletePermission(permission.id)
      : await deletePermissions(targets.map((item) => item.id))
    ElMessage.success(`已删除 ${result.deletedCount} 个功能`)
    await reload()
  } catch (exception) {
    // 已分配给角色的功能后端会拒绝删除，并给出原因
    ElMessage.error(messageOf(exception))
  } finally {
    deleting.value = false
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
        <h1>功能管理</h1>
        <p>功能即权限点，接口上声明的 @RequirePermission 引用的就是这里的编码</p>
      </div>
      <el-button v-if="can.create" type="primary" :disabled="busy" @click="openEditor()"
        >新增功能</el-button
      >
    </header>
    <section class="panel">
      <div class="toolbar">
        <el-input
          v-model="keyword"
          placeholder="搜索权限编码或名称"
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
          @click="removePermissions()"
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
          :data="permissions"
          row-key="id"
          empty-text="暂无功能，请新增功能或调整查询条件"
          @selection-change="(rows: Permission[]) => (selected = rows)"
        >
          <el-table-column type="selection" width="48" />
          <el-table-column prop="id" label="ID" width="120" />
          <el-table-column label="权限编码" min-width="190">
            <template #default="{ row }"
              ><span class="code-text">{{ row.code }}</span></template
            >
          </el-table-column>
          <el-table-column prop="name" label="功能名称" min-width="150" show-overflow-tooltip />
          <el-table-column prop="description" label="描述" min-width="260" show-overflow-tooltip>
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
          <!-- @vue-generic {Permission} -->
          <el-table-column v-if="can.update || can.delete" label="操作" width="140" fixed="right">
            <template #default="{ row }">
              <div class="row-actions">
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
                  @click="removePermissions(row)"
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
      :title="editing ? '编辑功能' : '新增功能'"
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
        <el-form-item label="权限编码" prop="code">
          <el-input
            v-model="form.code"
            maxlength="128"
            :disabled="!!editing"
            placeholder="例如 report:export"
          />
          <p class="form-hint">
            {{
              editing
                ? '编码创建后不可修改：接口上声明的就是它'
                : '新增的编码要有对应的接口才会生效，否则分配了也没有效果'
            }}
          </p>
        </el-form-item>
        <el-form-item label="功能名称" prop="name">
          <el-input
            v-model="form.name"
            maxlength="100"
            show-word-limit
            placeholder="请输入功能名称"
          />
        </el-form-item>
        <el-form-item label="功能描述" prop="description">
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
          <p class="form-hint">停用后所有角色立即失去这个功能，不需要逐个角色取消分配</p>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="saving" @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </main>
</template>
