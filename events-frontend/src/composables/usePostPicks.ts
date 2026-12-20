import { effectScope, ref, watch } from 'vue'
import { addPostPick, fetchPostPicks, prepareCsrf, removePostPick } from '@/api/account'
import { useSession } from './useSession'

/**
 * The slugs of the events picked for the Instagram posts. Module state and one request per visit, as
 * `useReports` does. Only an account the operator allowed asks at all.
 */
const picks = ref<ReadonlySet<string>>(new Set())
let loaded: Promise<void> | null = null
let watching = false

async function load(): Promise<void> {
  const { account } = useSession()
  const asked = account.value?.email
  let found: typeof picks.value = new Set()
  try {
    found = new Set(await fetchPostPicks())
  } catch {
    // Without the list the button still works; it just does not show an earlier pick.
  }
  // Another account may have signed in while the answer was on its way.
  if (account.value?.email === asked) picks.value = found
}

export function usePostPicks() {
  const { account, ready } = useSession()
  if (!watching) {
    watching = true
    // Detached, or the watcher stops with the first event page that closes.
    effectScope(true).run(() =>
      watch(account, (now, before) => {
        if (now === undefined || now?.email === before?.email) return
        picks.value = new Set()
        loaded = now?.canPickPosts ? load() : Promise.resolve()
      }),
    )
  }
  loaded ??= ready().then(() => (account.value?.canPickPosts ? load() : undefined))

  async function toggle(slug: string): Promise<void> {
    const remove = picks.value.has(slug)
    await prepareCsrf()
    await (remove ? removePostPick(slug) : addPostPick(slug))
    const next = new Set(picks.value)
    if (remove) next.delete(slug)
    else next.add(slug)
    picks.value = next
  }

  return { picks, toggle }
}
