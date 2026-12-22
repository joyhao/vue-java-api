import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import 'element-plus/theme-chalk/el-notification.css'

type NotificationState = NotificationPermission | 'unsupported'
function permission(): NotificationState {
  return 'Notification' in window ? Notification.permission : 'unsupported'
}

export const wsNotificationPermission = ref<NotificationState>(permission())
const originalTitle = document.title
let titleTimer: ReturnType<typeof setTimeout> | undefined
window.addEventListener('focus', () => { wsNotificationPermission.value = permission() })
document.addEventListener('visibilitychange', () => {
  if (!document.hidden) document.title = originalTitle
})

export async function enableWsNotifications() {
  if (permission() === 'unsupported') { ElMessage.info('当前浏览器不支持桌面通知'); return }
  try {
    wsNotificationPermission.value = await Notification.requestPermission()
    if (wsNotificationPermission.value === 'granted') ElMessage.success('桌面通知已开启')
    else ElMessage.info('请在浏览器设置中允许通知')
  } catch { ElMessage.info('请检查浏览器的通知权限设置') }
}

export function notifyWsInBackground(title: string, name: string) {
  if (!document.hidden && document.hasFocus()) return
  document.title = title + ' · ' + originalTitle
  clearTimeout(titleTimer)
  titleTimer = setTimeout(() => { document.title = originalTitle }, 15000)
  if (permission() === 'granted') {
    try { new Notification(title, { body: name }) } catch { /* Browser may disallow desktop notifications. */ }
  }
}
