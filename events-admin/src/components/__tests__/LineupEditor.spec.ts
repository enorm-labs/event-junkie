import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import { reactive } from 'vue'

import type { EventArtist, EventType } from '@/api/events'
import LineupEditor from '@/components/LineupEditor.vue'
import NamePicker from '@/components/NamePicker.vue'
import type { SetTimes } from '@/composables/useEventForm'

function editor(eventType: EventType, acts: EventArtist[]) {
  const ids = acts.map((act) => act.artistId)
  const state = reactive({
    lineup: acts,
    times: Object.fromEntries(ids.map((id) => [id, { day: 0, start: '', end: '' }])) as Record<
      number,
      SetTimes
    >,
    stages: Object.fromEntries(ids.map((id) => [id, ''])) as Record<number, string>,
    b2b: Object.fromEntries(ids.map((id) => [id, null])) as Record<number, number | null>,
  })
  const wrapper = mount(LineupEditor, {
    props: {
      eventType,
      nameOf: (id: number) => `Act ${id}`,
      nights: [],
      ...state,
      'onUpdate:lineup': (value: EventArtist[]) => (state.lineup = value),
    },
    global: { stubs: { NamePicker: true } },
  })
  return { wrapper, state }
}

const act = (artistId: number, billingOrder: number): EventArtist => ({
  artistId,
  role: 'SUPPORT',
  billingOrder,
  stage: null,
})

describe('LineupEditor', () => {
  it('adds a picked act to the bottom of the bill with the role its type gives', () => {
    const { wrapper, state } = editor('PARTY', [act(3, 4)])
    const row = { id: 12, name: 'New', slug: 'new' }
    wrapper.findComponent(NamePicker).vm.$emit('pick', row)
    expect(wrapper.emitted('pick')).toEqual([[row]])
    expect(state.lineup[1]).toEqual({ artistId: 12, role: 'DJ', billingOrder: 5, stage: null })
    expect(state.times[12]).toEqual({ day: 0, start: '', end: '' })
    expect(state.b2b[12]).toBeNull()
  })

  it('offers a b2b number for every pair of acts', () => {
    const { wrapper } = editor('PARTY', [act(1, 0), act(2, 1), act(3, 2), act(4, 3)])
    const labels = wrapper
      .find('[data-testid="b2b"]')
      .findAll('option')
      .map((option) => option.text())
    expect(labels).toEqual(['Solo', 'b2b 1', 'b2b 2'])
  })

  it('removes an act', async () => {
    const { wrapper, state } = editor('CONCERT', [act(1, 0), act(2, 1)])
    await wrapper.find('button[aria-label="Remove Act 1"]').trigger('click')
    expect(state.lineup.map((artist) => artist.artistId)).toEqual([2])
  })
})
