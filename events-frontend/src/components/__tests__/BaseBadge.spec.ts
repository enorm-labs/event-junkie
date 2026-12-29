import { describe, expect, it } from 'vitest'

import { mount } from '@vue/test-utils'
import BaseBadge from '@/components/BaseBadge.vue'

describe('BaseBadge', () => {
  it('sets the destructive text in the token made for its tint', () => {
    const classes = mount(BaseBadge, {
      props: { variant: 'destructive' },
      slots: { default: 'Cancelled' },
    }).classes()

    // --destructive on its own 10 % tint measured 4.0:1 in light theme (#7664).
    expect(classes).toEqual(
      expect.arrayContaining(['bg-destructive/10', 'text-destructive-on-tint']),
    )
    expect(classes).not.toContain('text-destructive')
  })
})
