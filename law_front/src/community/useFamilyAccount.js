import { onBeforeUnmount, onMounted } from 'vue'
import { accountChanged, stored } from './communityApi'

export function useFamilyAccount(onChange) {
  let owner
  let mounted = false

  function sync() {
    if (!mounted) return
    const accessToken = stored('access_token')
    if (owner?.accessToken === accessToken) return
    owner?.controller.abort()
    owner = { accessToken, controller: new AbortController() }
    onChange(owner)
  }

  function current(view) {
    sync()
    return Boolean(view && owner === view && !view.controller.signal.aborted)
  }

  function snapshot() {
    const view = owner
    return current(view) ? view : null
  }

  onMounted(() => {
    mounted = true
    window.addEventListener(accountChanged, sync)
    window.addEventListener('storage', sync)
    window.addEventListener('focus', sync)
    document.addEventListener('visibilitychange', sync)
    sync()
  })
  onBeforeUnmount(() => {
    mounted = false
    owner?.controller.abort()
    owner = undefined
    window.removeEventListener(accountChanged, sync)
    window.removeEventListener('storage', sync)
    window.removeEventListener('focus', sync)
    document.removeEventListener('visibilitychange', sync)
  })
  return { snapshot, current }
}
