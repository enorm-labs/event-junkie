import { describe, expect, it } from 'vitest'

import { mount } from '@vue/test-utils'
import EventPoster from '@/components/EventPoster.vue'

/**
 * The title a flyerless card sets large (#7467).
 *
 * The poster clips with `overflow-hidden`, so a word wider than the card was cut mid-letter at
 * 320 px. The title has to be allowed to break inside a word.
 */
describe('EventPoster', () => {
  const title = 'CANDLELIGHT KONZERT: WEIHNACHTSKLASSIKERABEND'

  it('lets a long word in the title break instead of being clipped', () => {
    const wrapper = mount(EventPoster, { props: { title, eyebrow: 'Sa 26.12.' } })
    const heading = wrapper.findAll('span').find((span) => span.text() === title)

    expect(heading?.classes()).toEqual(
      expect.arrayContaining(['break-words', 'hyphens-auto', 'line-clamp-4']),
    )
  })
})
