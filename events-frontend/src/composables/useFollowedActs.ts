import { computed, type MaybeRefOrGetter, shallowRef, toValue, watch } from 'vue'
import { fetchFollows } from '@/api/account'
import { useSession } from './useSession'

const NONE: ReadonlySet<string> = new Set()

/** The last answer and whose it is. Kept between pages, so the ticks stand at once while the next answer loads. */
const answer = shallowRef<{ email: string; slugs: ReadonlySet<string> } | null>(null)
/** The account a request is under way for, so components that ask together share it. */
let asking: string | null = null

async function load(email: string): Promise<void> {
  if (asking === email) return
  asking = email
  let slugs = NONE
  try {
    const follows = await fetchFollows()
    slugs = new Set(follows.flatMap((f) => (f.kind === 'artist' && f.slug ? [f.slug] : [])))
  } catch {
    // The ticks are a help on a public page; without them the line-up is complete.
  }
  // Another account may have signed in while the answer was on its way.
  if (asking !== email) return
  asking = null
  answer.value = { email, slugs }
}

/**
 * The slugs of the artists the account follows (#7964). Each component that mounts asks again, because a
 * follow button on another page changes them. Signed out, or while `wanted` is false, it asks nothing.
 */
export function useFollowedActs(wanted: MaybeRefOrGetter<boolean>) {
  const { account } = useSession()
  watch(
    () => (toValue(wanted) ? account.value?.email : undefined),
    (email) => {
      if (email) void load(email)
    },
    { immediate: true },
  )
  const followedActs = computed(() =>
    answer.value && answer.value.email === account.value?.email ? answer.value.slugs : NONE,
  )
  return { followedActs }
}
