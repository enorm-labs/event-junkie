<script setup lang="ts">
import { computed, onMounted } from 'vue'

import {
  DAILY_KIND_LABELS,
  type DailyCount,
  fetchDailyCounts,
  fetchShopClicks,
  type ShopClicks,
} from '@/api/counters'
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@/components/ui/table'
import { useLoad } from '@/composables/useLoad'

const shops = useLoad<ShopClicks[]>(() => fetchShopClicks(), [])
const daily = useLoad<DailyCount[]>(() => fetchDailyCounts(), [])

onMounted(shops.reload)
onMounted(daily.reload)

/** One row per day, one column per kind that has a count in the window. */
const kinds = computed(() =>
  Object.keys(DAILY_KIND_LABELS).filter((kind) =>
    daily.data.value.some((row) => row.kind === kind),
  ),
)
const days = computed(() => {
  const byDay = new Map<string, Map<string, number>>()
  for (const row of daily.data.value) {
    if (!byDay.has(row.day)) byDay.set(row.day, new Map())
    byDay.get(row.day)!.set(row.kind, row.count)
  }
  return [...byDay.entries()].map(([day, counts]) => ({ day, counts }))
})

const monthOf = (day: string) => day.slice(0, 7)
</script>

<template>
  <p class="text-sm text-muted-foreground">
    Counts with no visitor in them (#482). Clicks per ticket shop are kept per month for good; the
    daily counts go after 90 days. Only visitors in a browser count.
  </p>

  <section class="space-y-2">
    <h2 class="text-lg font-semibold">Clicks per ticket shop</h2>
    <p v-if="shops.loading.value" class="text-muted-foreground">Loading the shop clicks…</p>
    <p v-else-if="shops.error.value" class="text-destructive" role="alert">
      {{ shops.error.value }}
    </p>
    <div v-else class="overflow-hidden rounded-lg border">
      <Table>
        <TableHeader class="bg-muted">
          <TableRow>
            <TableHead>Month</TableHead>
            <TableHead>Shop</TableHead>
            <TableHead class="text-right">Clicks</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          <TableRow
            v-for="row in shops.data.value"
            :key="`${row.month} ${row.shopHost}`"
            data-testid="shop-row"
          >
            <TableCell class="tabular-nums">{{ monthOf(row.month) }}</TableCell>
            <TableCell class="break-words whitespace-normal">{{ row.shopHost }}</TableCell>
            <TableCell class="text-right tabular-nums">{{ row.clicks }}</TableCell>
          </TableRow>
          <TableRow v-if="!shops.data.value.length">
            <TableCell class="h-24 text-center" colspan="3" data-testid="no-shops">
              No click on a ticket or source link yet.
            </TableCell>
          </TableRow>
        </TableBody>
      </Table>
    </div>
  </section>

  <section class="space-y-2">
    <h2 class="text-lg font-semibold">Per day, last 30 days</h2>
    <p v-if="daily.loading.value" class="text-muted-foreground">Loading the daily counts…</p>
    <p v-else-if="daily.error.value" class="text-destructive" role="alert">
      {{ daily.error.value }}
    </p>
    <div v-else class="overflow-x-auto rounded-lg border">
      <Table>
        <TableHeader class="bg-muted">
          <TableRow>
            <TableHead>Day</TableHead>
            <TableHead v-for="kind in kinds" :key="kind" class="text-right">
              {{ DAILY_KIND_LABELS[kind] }}
            </TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          <TableRow v-for="row in days" :key="row.day" data-testid="day-row">
            <TableCell class="tabular-nums">{{ row.day }}</TableCell>
            <TableCell v-for="kind in kinds" :key="kind" class="text-right tabular-nums">
              {{ row.counts.get(kind) ?? 0 }}
            </TableCell>
          </TableRow>
          <TableRow v-if="!days.length">
            <TableCell class="h-24 text-center" data-testid="no-days">
              Nothing counted in the last 30 days.
            </TableCell>
          </TableRow>
        </TableBody>
      </Table>
    </div>
  </section>
</template>
