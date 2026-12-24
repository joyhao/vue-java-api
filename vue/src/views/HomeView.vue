<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { currentUser, hasPermission } from '@/api/auth-state'
import { useRoute, useRouter } from 'vue-router'
import request from '@/api/request'
import { ElMessage } from 'element-plus'
import { getErrorMessage as messageOf } from '@/api/errors'
import { PERMISSION } from '@/constants/permissions'

interface FeatureCard {
  to: string
  title: string
  text: string
  cta: string
  variant: string
  /** 图标的 path，按顺序绘制 */
  paths: string[]
}

const route = useRoute()
const router = useRouter()
const loggingOut = ref(false)
const displayName = computed(() => currentUser.value?.name || currentUser.value?.account || '加载中…')
const avatarText = computed(() => currentUser.value ? Array.from(displayName.value)[0]?.toUpperCase() : '…')

// 菜单按权限显示。这里只决定“看不看得见”，后端对每个接口都会再校验一次。
const accessCards = computed<FeatureCard[]>(() => {
  // 顺序按配置的依赖关系排：先有功能，才能给角色分配；有了角色，才能分配给用户
  const cards: Array<FeatureCard & { shown: boolean }> = [
    {
      to: '/ws-uploads',
      shown: hasPermission(PERMISSION.WS_FILE_MANAGE),
      title: 'WebSocket 文件上传',
      text: '通过独立 WebSocket 通道上传文件，查看传输速率与耗时。',
      cta: '进入 WebSocket 上传',
      variant: 'blue',
      paths: ['M12 16V4', 'm7 9 5-5 5 5', 'M4 16v4h16v-4'],
    },
    {
      to: '/images',
      shown: hasPermission(PERMISSION.IMAGE_LIST),
      title: '图片管理',
      text: '同步图片目录，按名称搜索，查看缩略图和原图。',
      cta: '进入图片管理',
      variant: 'teal',
      paths: ['M4 5h16a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1z', 'm8.5 14 2.5-3 3 4 2-2.5 2.5 3', 'M8.5 9.5h.01'],
    },
    {
      to: '/permissions',
      shown: hasPermission(PERMISSION.PERMISSION_LIST),
      title: '功能管理',
      text: '维护功能（权限点）的编码、名称与状态，停用后对所有角色立即失效。',
      cta: '进入功能管理',
      variant: 'amber',
      paths: ['M6 11V8a6 6 0 0 1 12 0v3', 'M5 13a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v5a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2z'],
    },
    {
      to: '/roles',
      shown: hasPermission(PERMISSION.ROLE_LIST),
      title: '角色管理',
      text: '维护角色与状态，为角色分配功能权限，改动即时生效。',
      cta: '进入角色管理',
      variant: 'violet',
      paths: ['M12 3l7 3v5c0 4.6-3 8.2-7 10-4-1.8-7-5.4-7-10V6z', 'm9 12 2 2 4-4'],
    },
    {
      to: '/users',
      shown: hasPermission(PERMISSION.USER_LIST),
      title: '用户管理',
      text: '维护用户资料与状态，支持分页查询、编辑和批量操作。',
      cta: '进入用户管理',
      variant: 'blue',
      paths: [
        'M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2',
        'M13 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0',
        'M22 21v-2a4 4 0 0 0-3-3.9',
        'M16 3.1a4 4 0 0 1 0 7.8',
      ],
    },
  ]
  return cards.filter((card) => card.shown)
})

const videoCard: FeatureCard = {
  to: '/videos',
  title: '视频列表',
  text: '按接口返回字段自动展示视频数据，支持关键字搜索与分页。',
  cta: '进入视频列表',
  variant: 'teal',
  paths: ['M5.5 5h8a3 3 0 0 1 3 3v8a3 3 0 0 1-3 3h-8a3 3 0 0 1-3-3V8a3 3 0 0 1 3-3z', 'm17 10 4.5-2.5v9L17 14', 'm8.5 9.5 4 2.5-4 2.5z'],
}
const showVideos = hasPermission(PERMISSION.VIDEO_LIST)
const nothingToShow = computed(() => !accessCards.value.length && !showVideos)

// 被路由守卫拦下时带着 denied 回到首页：提示一次并把参数从地址栏去掉，刷新不再重复提示
onMounted(() => {
  const denied = route.query.denied
  if (typeof denied !== 'string') return
  ElMessage.warning(`你的账号没有访问该页面的权限（需要 ${denied}），请联系管理员`)
  void router.replace({ name: 'home' })
})

async function logout() {
  if (loggingOut.value) return
  loggingOut.value = true
  try {
    await request.post('/auth/logout')
    currentUser.value = null
    await router.replace('/login')
  } catch (error) {
    ElMessage.error(messageOf(error))
  } finally {
    loggingOut.value = false
  }
}
</script>

<template>
  <main class="home">
    <div class="account-bar">
      <div class="profile-menu">
        <button class="profile-trigger" type="button" aria-label="用户菜单">
          <span class="account-avatar" aria-hidden="true">{{ avatarText }}</span>
          <strong :title="displayName">{{ displayName }}</strong>
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true"><path d="m7 10 5 5 5-5" /></svg>
        </button>
        <div class="profile-dropdown">
          <button class="profile-logout" type="button" :disabled="loggingOut" @click="logout">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true"><path d="M9 4H5a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h4M14 8l4 4-4 4M8 12h13" /></svg>
            {{ loggingOut ? '退出中…' : '退出登录' }}
          </button>
        </div>
      </div>
    </div>

    <section v-if="accessCards.length" class="section" aria-label="权限管理">
      <div class="section__head">
        <h2>管理功能</h2>
        <span>文件、图片、功能、角色与用户</span>
      </div>
      <div class="grid">
        <RouterLink v-for="card in accessCards" :key="card.to" :to="card.to" class="feature" :class="`feature--${card.variant}`">
          <div class="feature__top">
            <span class="feature__icon">
              <svg
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="1.8"
                stroke-linecap="round"
                stroke-linejoin="round"
                aria-hidden="true"
              >
                <path v-for="d in card.paths" :key="d" :d="d" />
              </svg>
            </span>
            <span class="feature__arrow">↗</span>
          </div>
          <h3>{{ card.title }}</h3>
          <p>{{ card.text }}</p>
          <span class="feature__cta">{{ card.cta }}</span>
        </RouterLink>
      </div>
    </section>

    <section v-if="showVideos" class="section" aria-label="功能列表">
      <div class="section__head">
        <h2>功能导航</h2>
        <span>选择模块开始使用</span>
      </div>
      <div class="grid">
        <RouterLink :to="videoCard.to" class="feature" :class="`feature--${videoCard.variant}`">
          <div class="feature__top">
            <span class="feature__icon">
              <svg
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="1.8"
                stroke-linecap="round"
                stroke-linejoin="round"
                aria-hidden="true"
              >
                <path v-for="d in videoCard.paths" :key="d" :d="d" />
              </svg>
            </span>
            <span class="feature__arrow">↗</span>
          </div>
          <h3>{{ videoCard.title }}</h3>
          <p>{{ videoCard.text }}</p>
          <span class="feature__cta">{{ videoCard.cta }}</span>
        </RouterLink>
      </div>
    </section>

    <section v-if="nothingToShow" class="section" aria-label="暂无权限">
      <div class="empty-notice">
        <h2>你的账号还没有分配任何功能权限</h2>
        <p>请联系管理员为你的账号分配角色。当前角色：{{ currentUser?.roles.join('、') || '无' }}</p>
      </div>
    </section>
  </main>
</template>

<style scoped lang="scss">
.profile-menu { position: relative; margin-left: auto; z-index: 5; padding-bottom: 10px; margin-bottom: -10px; }
.profile-trigger { display: flex; align-items: center; gap: 10px; border: 1px solid #e1eae5; border-radius: 14px; padding: 7px 11px 7px 7px; background: #ffffffc9; color: #365448; cursor: pointer; font: inherit; strong { max-width: 180px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; font-size: 13px; font-weight: 600; } > svg { width: 16px; height: 16px; color: #8a9c92; } }
.profile-dropdown { position: absolute; top: 100%; right: 0; width: 168px; padding: 6px; background: white; border: 1px solid #e4ece7; border-radius: 12px; box-shadow: 0 12px 32px #203b3414; visibility: hidden; opacity: 0; transform: translateY(-4px); transition: opacity .15s, transform .15s, visibility .15s; }
.profile-menu:hover .profile-dropdown, .profile-menu:focus-within .profile-dropdown { visibility: visible; opacity: 1; transform: translateY(0); }
.profile-logout { display: flex; align-items: center; gap: 9px; width: 100%; border: 0; padding: 11px 12px; border-radius: 8px; background: transparent; color: #b35461; font: inherit; font-size: 13px; cursor: pointer; svg { width: 17px; height: 17px; } &:hover { background: #fff1f3; } &:disabled { opacity: .6; cursor: wait; } }
.profile-trigger:focus-visible, .profile-logout:focus-visible { outline: 2px solid #26705b; outline-offset: 3px; }

.account-bar { display: flex; align-items: center; justify-content: space-between; gap: 16px; margin-bottom: 22px; }
.account-bar__label { color: #718579; font-size: 13px; }
.account-bar__user { display: flex; align-items: center; gap: 12px; min-width: 0; }
.account-avatar { display: grid; place-items: center; width: 42px; height: 42px; flex-shrink: 0; border-radius: 14px; background: linear-gradient(135deg, #dbeafe, #ccfbf1); color: #287764; font-size: 18px; font-weight: 700; border: 1px solid #d9e9e3; }
.account-info { display: flex; flex-direction: column; gap: 3px; min-width: 0; strong { max-width: 180px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 13px; color: #344e43; } > span { font-size: 11px; color: #87988e; } }
.logout-button { display: flex; align-items: center; gap: 6px; flex-shrink: 0; padding: 9px 12px; margin-left: 8px; border: 1px solid #dfe8e2; border-radius: 9px; color: #60776a; background: #ffffffc9; font: inherit; font-size: 12px; cursor: pointer; svg { width: 16px; height: 16px; } &:hover:not(:disabled) { color: #b04d58; border-color: #ebcfd2; background: #fff8f8; } &:disabled { opacity: .6; cursor: wait; } &:focus-visible { outline: 2px solid #26705b; outline-offset: 3px; } }
@media (max-width: 480px) { .account-bar__label { display: none; } .account-bar__user { width: 100%; } .account-info { flex: 1; } .account-info strong { max-width: 140px; } .logout-button { margin-left: auto; } }

.home {
  --home-ink: #1f2d27;
  --home-muted: #78867f;

  min-height: 100vh;
  min-height: 100dvh;
  max-width: 1120px;
  margin: 0 auto;
  padding: 24px 24px 40px;
  background:
    radial-gradient(circle at 12% -8%, rgba(147, 197, 253, 0.28), transparent 42%),
    radial-gradient(circle at 92% 4%, rgba(167, 243, 208, 0.32), transparent 40%),
    linear-gradient(160deg, #f4f8f6 0%, #f7f9ff 55%, #fdf8f2 100%);
}

.hero {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 300px;
  align-items: center;
  gap: 32px;
  padding: 40px 8px 36px;
}
.hero__badge {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 7px 14px;
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: #3f6b8c;
  background: rgba(255, 255, 255, 0.72);
  border: 1px solid rgba(255, 255, 255, 0.9);
  border-radius: 999px;
  box-shadow: 0 6px 18px rgba(31, 45, 39, 0.05);
}
.hero__badge-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #22c55e;
  box-shadow: 0 0 0 4px rgba(34, 197, 94, 0.16);
}
.hero h1 {
  margin: 22px 0 12px;
  font-size: clamp(42px, 7vw, 68px);
  font-weight: 750;
  letter-spacing: -0.045em;
  line-height: 1;
  background: linear-gradient(110deg, #1f3b5c 0%, #3b82f6 45%, #14b8a6 100%);
  -webkit-background-clip: text;
  background-clip: text;
  -webkit-text-fill-color: transparent;
}
.hero__content p {
  max-width: 520px;
  margin: 0;
  font-size: 15px;
  line-height: 1.8;
  color: var(--home-muted);
}
.hero__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 24px;
  span {
    padding: 6px 12px;
    font-size: 12px;
    color: #5b6b63;
    background: rgba(255, 255, 255, 0.66);
    border: 1px solid rgba(224, 231, 225, 0.9);
    border-radius: 8px;
  }
}
.hero__art {
  position: relative;
  height: 190px;
}
.hero__orb {
  position: absolute;
  inset: 8px 26px 12px;
  border-radius: 50%;
  background: radial-gradient(circle at 32% 28%, #bbf7d0, #93c5fd 52%, #c4b5fd 100%);
  opacity: 0.65;
  filter: blur(3px);
}
.hero__card {
  position: absolute;
  width: 174px;
  height: 118px;
  border-radius: 20px;
  background: rgba(255, 255, 255, 0.72);
  border: 1px solid rgba(255, 255, 255, 0.92);
  box-shadow: 0 22px 44px rgba(31, 45, 39, 0.14);
  backdrop-filter: blur(10px);
}
.hero__card--back {
  top: 12px;
  left: 92px;
  transform: rotate(9deg);
}
.hero__card--front {
  top: 56px;
  left: 26px;
  display: flex;
  flex-direction: column;
  gap: 9px;
  padding: 18px;
  transform: rotate(-6deg);
  animation: float 6s ease-in-out infinite;
}
.hero__bar {
  height: 8px;
  border-radius: 99px;
  background: linear-gradient(90deg, #93c5fd, #a7f3d0);
}
.hero__bar--short {
  width: 58%;
}
.hero__block {
  flex: 1;
  border-radius: 12px;
  background: linear-gradient(135deg, rgba(147, 197, 253, 0.4), rgba(167, 243, 208, 0.4));
}
@keyframes float {
  0%,
  100% {
    transform: rotate(-6deg) translateY(0);
  }
  50% {
    transform: rotate(-6deg) translateY(-9px);
  }
}

.section {
  margin-top: 30px;
}
.section__head {
  display: flex;
  align-items: baseline;
  gap: 12px;
  margin: 0 4px 16px;
  h2 {
    margin: 0;
    font-size: 17px;
    font-weight: 700;
    color: var(--home-ink);
  }
  span {
    font-size: 12px;
    color: var(--home-muted);
  }
}
.grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(280px, 1fr));
  gap: 18px;
}

.feature {
  --accent: #3b82f6;
  --accent-gradient: linear-gradient(100deg, #3b82f6, #6366f1);
  --accent-soft: #dbeafe;

  position: relative;
  display: flex;
  flex-direction: column;
  min-height: 236px;
  padding: 26px;
  overflow: hidden;
  color: inherit;
  text-decoration: none;
  background: #fff;
  border: 1px solid rgba(224, 231, 225, 0.9);
  border-radius: 22px;
  box-shadow: 0 10px 30px rgba(31, 45, 39, 0.05);
  transition:
    transform 0.25s ease,
    box-shadow 0.25s ease,
    border-color 0.25s ease;

  &::before {
    content: '';
    position: absolute;
    inset: 0 0 auto;
    height: 4px;
    background: var(--accent-gradient);
  }
  &::after {
    content: '';
    position: absolute;
    top: -70px;
    right: -70px;
    width: 170px;
    height: 170px;
    border-radius: 50%;
    background: var(--accent-soft);
    opacity: 0.55;
    transition: transform 0.35s ease;
  }
  &:hover {
    transform: translateY(-5px);
    border-color: transparent;
    box-shadow: 0 22px 48px rgba(31, 45, 39, 0.13);
  }
  &:hover::after {
    transform: scale(1.3);
  }
  &:hover .feature__arrow {
    transform: translate(3px, -3px);
  }
}
.feature--teal {
  --accent: #0d9488;
  --accent-gradient: linear-gradient(100deg, #0ea5e9, #14b8a6);
  --accent-soft: #ccfbf1;
}
.feature--violet {
  --accent: #7c3aed;
  --accent-gradient: linear-gradient(100deg, #8b5cf6, #6366f1);
  --accent-soft: #ede9fe;
}
.feature--amber {
  --accent: #d97706;
  --accent-gradient: linear-gradient(100deg, #f59e0b, #f97316);
  --accent-soft: #fef3c7;
}
.empty-notice {
  padding: 36px 26px;
  text-align: center;
  background: #fff;
  border: 1px dashed #d5e0d9;
  border-radius: 22px;
  h2 {
    margin: 0 0 8px;
    font-size: 18px;
    color: var(--home-ink);
  }
  p {
    margin: 0;
    font-size: 14px;
    color: var(--home-muted);
  }
}
.feature__top {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
}
.feature__icon {
  display: grid;
  place-items: center;
  width: 52px;
  height: 52px;
  color: #fff;
  background: var(--accent-gradient);
  border-radius: 16px;
  box-shadow: 0 12px 24px -8px var(--accent);
  svg {
    width: 26px;
    height: 26px;
  }
}
.feature__arrow {
  font-size: 22px;
  line-height: 1;
  color: #b4c0b9;
  transition: transform 0.25s ease;
}
.feature h3 {
  position: relative;
  z-index: 1;
  margin: 22px 0 8px;
  font-size: 20px;
  font-weight: 700;
  color: var(--home-ink);
}
.feature p {
  position: relative;
  z-index: 1;
  flex: 1;
  margin: 0;
  font-size: 14px;
  line-height: 1.75;
  color: var(--home-muted);
}
.feature__cta {
  position: relative;
  z-index: 1;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-top: 20px;
  font-size: 13px;
  font-weight: 650;
  color: var(--accent);
  &::after {
    content: '→';
    transition: transform 0.25s ease;
  }
}
.feature:hover .feature__cta::after {
  transform: translateX(4px);
}

.test-panel {
  display: flex;
  gap: 20px;
  padding: 26px;
  background: #fff;
  border: 1px solid rgba(224, 231, 225, 0.9);
  border-radius: 22px;
  box-shadow: 0 10px 30px rgba(31, 45, 39, 0.05);
}
.test-panel__icon {
  flex: 0 0 52px;
  display: grid;
  place-items: center;
  width: 52px;
  height: 52px;
  color: #fff;
  background: linear-gradient(100deg, #10b981, #34d399);
  border-radius: 16px;
  box-shadow: 0 12px 24px -8px #10b981;
  svg {
    width: 26px;
    height: 26px;
  }
}
.test-panel__body {
  flex: 1;
  min-width: 0;
  h3 {
    margin: 2px 0 6px;
    font-size: 17px;
    color: var(--home-ink);
  }
  p {
    margin: 0;
    font-size: 14px;
    line-height: 1.75;
    color: var(--home-muted);
  }
}
.test-panel__actions {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-top: 18px;
}
.test-panel__status {
  font-size: 12px;
  font-weight: 600;
  color: #10b981;
}
.test-panel__result {
  max-height: 260px;
  margin: 18px 0 0;
  padding: 16px;
  overflow: auto;
  font-size: 13px;
  line-height: 1.7;
  color: #a7f3d0;
  white-space: pre-wrap;
  word-break: break-all;
  background: #12251f;
  border-radius: 14px;
}

@media (max-width: 760px) {
  .home {
    padding: 16px 16px 32px;
  }
  .hero {
    grid-template-columns: 1fr;
    padding: 28px 4px 20px;
  }
  .hero__art {
    display: none;
  }
  .test-panel {
    flex-direction: column;
    gap: 16px;
  }
}
</style>
