<script setup lang="ts">
import { onMounted, onUnmounted, reactive, ref } from 'vue'
import { isAxiosError } from 'axios'
import { ElMessage } from 'element-plus'
import AuthenticatedImage from '@/components/AuthenticatedImage.vue'
import { getErrorMessage as messageOf } from '@/api/errors'
import { hasPermission } from '@/api/auth-state'
import { PERMISSION } from '@/constants/permissions'
import { usePagedList } from '@/composables/usePagedList'
import {
  getImages,
  getImageSyncState,
  syncImages,
  watchImageSync,
  type ImageItem,
} from '@/api/images'

// 按钮按权限显示。只影响展示：后端对每个接口都会再校验一次。
const canSync = hasPermission(PERMISSION.IMAGE_SYNC)

const keyword = ref('')
const query = reactive({ pageNumber: 1, pageSize: 24, keyword: '' })
const {
  rows: images,
  total,
  loading,
  error,
  load,
  reload,
  changePage,
  resizePage,
} = usePagedList<ImageItem>((params, withCount) => getImages({ ...params, withCount }), query)
/** 是否有同步正在进行，不限于本页面发起的；同步期间列表照常可以浏览 */
const syncing = ref(false)
let stopWatchingSync: (() => void) | undefined
/** 本页面发起的同步编号；被 409 拒绝时没有自己的编号，只等正在进行的那一次 */
let mySyncId: string | null = null

function search() {
  query.keyword = keyword.value.trim()
  void reload()
}

async function refresh() {
  await load()
}

async function onSync() {
  if (syncing.value) return
  // 先进入同步中：按钮立刻转成 loading 并禁用，请求返回之前的连点不会再多发一次
  syncing.value = true
  try {
    mySyncId = await syncImages()
  } catch (exception) {
    // 已经有同步在进行：不算错误，接着去查它的结果
    if (isAxiosError(exception) && exception.response?.status === 409) {
      mySyncId = null
      ElMessage.info('已有同步正在进行，正在等待它完成')
    } else {
      syncing.value = false
      ElMessage.error(messageOf(exception))
      return
    }
  }
  watchSync()
}

/** 同步在后台进行：期间每隔两秒查一次状态，结束后提示结果并刷新列表，然后停止查询 */
function watchSync() {
  stopWatchingSync?.()
  stopWatchingSync = watchImageSync((state) => {
    syncing.value = false
    if (state?.status === 'DONE' && state.result) {
      const result = state.result
      // 等待期间可能又有人发起了新的同步，状态里已经是它的结果：只提示已同步，不显示它的数字
      if (mySyncId && state.id !== mySyncId) {
        ElMessage.success('图片目录已同步')
      } else {
        ElMessage.success(
          `同步完成：扫描 ${result.scanned} 个，新增 ${result.inserted}，更新 ${result.updated}，移除 ${result.removed}`,
        )
      }
      void reload()
    } else if (state?.status === 'FAILED') {
      ElMessage.error(state.message || '图片同步失败，请稍后重试')
    } else {
      ElMessage.warning('没能查到同步结果，请稍后刷新页面查看')
    }
  })
}

// ==================== 预览 ====================
const previewVisible = ref(false)
const preview = ref<ImageItem | null>(null)

function openPreview(image: ImageItem) {
  preview.value = image
  previewVisible.value = true
}

/** 接口返回的是带协议和主机的地址；图片统一带登录态经 request 加载，这里只保留 /api 之后的部分 */
function requestPath(url: string) {
  const path = /^https?:\/\/[^/]+(\/.*)$/i.exec(url)?.[1] ?? url
  return path.replace(/^\/api\//, '/')
}

function dimensions(image: ImageItem) {
  return image.width != null && image.height != null
    ? `${image.width} × ${image.height}`
    : '尺寸未知'
}

function formatSize(bytes: number) {
  if (!bytes || bytes <= 0) return '0 B'
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  const index = Math.min(Math.floor(Math.log(bytes) / Math.log(1024)), units.length - 1)
  return `${(bytes / 1024 ** index).toFixed(index === 0 ? 0 : 1)} ${units[index]}`
}

onMounted(async () => {
  void refresh()
  // 打开页面时如果已经有同步在进行（例如在别的页面发起的），接着等它的结果；平时不发起同步相关的请求
  try {
    if ((await getImageSyncState())?.status === 'RUNNING') {
      syncing.value = true
      watchSync()
    }
  } catch {
    // 查不到同步状态不影响浏览列表
  }
})
onUnmounted(() => stopWatchingSync?.())
</script>

<template>
  <main class="management-page">
    <header class="page-header">
      <div>
        <RouterLink to="/" class="back-link">← 返回工作台</RouterLink>
        <h1>图片管理</h1>
        <p>扫描图片目录并同步，按名称搜索和预览图片</p>
      </div>
      <div class="page-actions">
        <el-button
          v-if="canSync"
          type="primary"
          :loading="syncing"
          :disabled="loading"
          @click="onSync"
          >{{ syncing ? '同步中…' : '同步图片数据' }}</el-button
        >
      </div>
    </header>
    <section class="panel">
      <div class="toolbar">
        <el-input
          v-model="keyword"
          placeholder="搜索文件名"
          clearable
          maxlength="100"
          :disabled="loading"
          @keyup.enter="search"
          @clear="search"
        />
        <el-button :disabled="loading" @click="search">查询</el-button>
        <el-button :disabled="loading" @click="refresh">刷新</el-button>
      </div>
      <el-alert
        v-if="error"
        :title="error"
        type="error"
        show-icon
        :closable="false"
        class="error-alert"
      />
      <div v-loading="loading" class="gallery">
        <p v-if="!images.length && !loading" class="gallery__empty">
          暂无图片，请先同步图片目录或调整查询条件
        </p>
        <button
          v-for="image in images"
          :key="image.id"
          type="button"
          class="image-card"
          :title="image.name"
          @click="openPreview(image)"
        >
          <span class="image-card__thumb">
            <AuthenticatedImage :src="requestPath(image.thumbnailUrl)" :alt="image.name" />
          </span>
          <span class="image-card__name">{{ image.name }}</span>
          <span class="image-card__meta"
            >{{ dimensions(image) }} · {{ formatSize(image.size) }}</span
          >
        </button>
      </div>
      <div class="pagination">
        <el-pagination
          v-model:current-page="query.pageNumber"
          v-model:page-size="query.pageSize"
          :total="total"
          :page-sizes="[24, 48, 96]"
          :disabled="loading"
          layout="total, sizes, prev, pager, next"
          background
          @current-change="changePage"
          @size-change="resizePage"
        />
      </div>
    </section>

    <el-dialog
      v-model="previewVisible"
      :title="preview?.name ?? '图片预览'"
      width="min(1040px, 94vw)"
      destroy-on-close
    >
      <template v-if="preview">
        <div class="preview__stage">
          <!-- 图片由 Nginx 静态托管时直接用它的地址；没有配置时原图要带登录态，经 request 加载 -->
          <img v-if="preview.publicUrl" :src="preview.publicUrl" :alt="preview.name" />
          <AuthenticatedImage v-else :src="requestPath(preview.contentUrl)" :alt="preview.name" />
        </div>
        <dl class="preview__meta">
          <div>
            <dt>尺寸</dt>
            <dd>{{ dimensions(preview) }}</dd>
          </div>
          <div>
            <dt>大小</dt>
            <dd>{{ formatSize(preview.size) }}</dd>
          </div>
        </dl>
      </template>
    </el-dialog>
  </main>
</template>

<style scoped lang="scss">
.page-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-shrink: 0;
}

.gallery {
  display: grid;
  flex: 1;
  grid-template-columns: repeat(auto-fill, minmax(180px, 1fr));
  gap: 16px;
  align-content: start;
  min-height: 0;
  padding: 4px;
  overflow-y: auto;
}

.gallery__empty {
  grid-column: 1 / -1;
  margin: 0;
  padding: 48px 0;
  color: #78867f;
  font-size: 14px;
  text-align: center;
}

.image-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  padding: 10px;
  color: inherit;
  font: inherit;
  text-align: left;
  background: #fff;
  border: 1px solid #e0e7e1;
  border-radius: 12px;
  cursor: pointer;
  transition:
    transform 0.2s ease,
    border-color 0.2s ease,
    box-shadow 0.2s ease;

  &:hover {
    border-color: var(--el-color-primary-light-5);
    box-shadow: 0 8px 20px rgba(31, 45, 39, 0.08);
    transform: translateY(-2px);
  }

  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
}

.image-card__thumb {
  display: block;
  aspect-ratio: 1;
  overflow: hidden;
  background: #f3f6f4;
  border-radius: 8px;

  img {
    display: block;
    width: 100%;
    height: 100%;
    object-fit: cover;
  }

  // 图片还在下载时没有 src，先藏起来，不显示浏览器的破图图标
  img:not([src]) {
    visibility: hidden;
  }
}

.image-card__name,
.image-card__meta {
  display: block;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.image-card__name {
  font-size: 14px;
  font-weight: 600;
}

.image-card__meta {
  color: #78867f;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.preview__stage {
  display: flex;
  justify-content: center;
  min-height: 200px;
  background: #f3f6f4;
  border-radius: 12px;

  img {
    display: block;
    max-width: 100%;
    max-height: 70vh;
    object-fit: contain;
  }
}

.preview__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 32px;
  margin: 16px 0 0;
  color: #4b5f55;
  font-size: 13px;

  div {
    display: flex;
    gap: 8px;
  }

  dt {
    color: #78867f;
  }

  dd {
    margin: 0;
    font-weight: 600;
  }
}
</style>
