<template>
    <section class="profile-activity" aria-labelledby="profile-activity-title">
        <header>
            <h2 id="profile-activity-title">创作活动</h2>
            <div role="group" aria-label="创作活动统计方式">
                <button type="button" :aria-pressed="!weekly" @click="setWeekly(false)">每天</button>
                <button type="button" :aria-pressed="weekly" @click="setWeekly(true)">每周</button>
            </div>
        </header>
        <div class="calendar-scroll">
            <div class="calendar" :style="{ '--columns': weeks.length }" dir="ltr">
                <div ref="grid" class="calendar-cells" :class="{ 'single-row': weekly }" @mouseleave="hover = null">
                    <button v-for="(point, index) in points" :key="point.date" type="button"
                        :style="!weekly && index === 0 ? { gridRowStart: offset + 1 } : undefined"
                        :data-level="level(point.articleCount)" :tabindex="index === focusIndex ? 0 : -1"
                        :aria-label="describe(point)" :title="describe(point)"
                        @focus="selected = index" @click="selected = index" @mouseenter="hover = index"
                        @blur="selected = null" @keydown="move($event, index)"></button>
                </div>
                <div class="calendar-months" aria-hidden="true">
                    <span v-for="month in months" :key="month.column" :style="{ gridColumn: month.column }">{{ month.label }}</span>
                </div>
            </div>
        </div>
        <footer>
            <span>{{ current ? describe(current) : `近 ${days.length} 天，累计创作 ${total} 篇` }}</span>
            <div class="legend" aria-hidden="true">少<i v-for="n in 5" :key="n" :data-level="n - 1"></i>多</div>
        </footer>
        <p>仅统计当前已发布的文章，按创建日期计算。</p>
    </section>
</template>

<script setup>
import { computed, ref } from 'vue';

const props = defineProps({ days: { type: Array, required: true } });
const weekly = ref(false);
const selected = ref(null);
const hover = ref(null);
const grid = ref(null);
// API dates represent calendar days in Shanghai. Keep their weekday independent of browser time zone.
const offset = computed(() => (new Date(props.days[0].date + 'T00:00:00Z').getUTCDay() + 6) % 7);
const weeks = computed(() => {
    const groups = [];
    props.days.forEach(({ date, articleCount }, index) => {
        const column = Math.floor((index + offset.value) / 7);
        const week = groups[column] ??= { date, end: date, articleCount: 0 };
        week.end = date;
        week.articleCount += articleCount;
    });
    return groups;
});
const months = computed(() => {
    const labels = [];
    weeks.value.forEach(({ end }, index) => {
        const month = Number(end.slice(5, 7));
        const previous = labels.at(-1);
        if (previous && (previous.month === month || index + 1 - previous.column < 3)) return;
        if (index + 2 <= weeks.value.length) labels.push({ column: index + 1, month, label: month + '月' });
    });
    return labels;
});
const points = computed(() => weekly.value ? weeks.value : props.days);
const total = computed(() => props.days.reduce((sum, day) => sum + day.articleCount, 0));
const focusIndex = computed(() => selected.value ?? points.value.length - 1);
const current = computed(() => points.value[hover.value ?? selected.value]);
const maximum = computed(() => Math.max(1, ...points.value.map(point => point.articleCount)));
const level = count => count ? Math.ceil(count / maximum.value * 4) : 0;

function describe(point) {
    const date = point.end ? `${point.date} 至 ${point.end}` : point.date;
    return `${date}，创作 ${point.articleCount} 篇`;
}

function setWeekly(value) {
    selected.value = null;
    hover.value = null;
    weekly.value = value;
}

function move(event, index) {
    const step = weekly.value ? 1 : 7;
    const last = points.value.length - 1;
    const next = {
        ArrowUp: index - 1, ArrowDown: index + 1, ArrowLeft: index - step, ArrowRight: index + step,
        Home: 0, End: last
    }[event.key];
    if (next == null) return;
    event.preventDefault();
    hover.value = null;
    grid.value.children[Math.max(0, Math.min(next, last))].focus();
}
</script>

<style scoped>
.profile-activity {
    --intensity: #16864c;
    margin-top: 32px;
    font-variant-numeric: tabular-nums;
}
[data-theme="dark"] .profile-activity { --intensity: #5cd593; }
header, footer, .legend { display: flex; align-items: center; justify-content: space-between; gap: 6px; }
header { margin-bottom: 12px; }
header h2 { font-size: 16px; font-weight: 650; }
header button, .calendar-cells button { border: 0; padding: 0; background: transparent; }
header button { font: inherit; font-size: 13px; color: var(--text-color-secondary); padding: 5px 0 5px 14px; }
header button[aria-pressed="true"] { font-weight: 600; color: var(--text-color-primary); }
.calendar-scroll { overflow-x: auto; direction: rtl; padding: 3px; margin: -3px; scrollbar-width: thin; }
.calendar { min-width: calc(var(--columns) * 12px); }
.calendar-cells, .calendar-months {
    display: grid;
    grid-template-columns: repeat(var(--columns), minmax(0, 1fr));
    gap: 3px;
}
.calendar-cells { grid-template-rows: repeat(7, auto); grid-auto-flow: column; }
.calendar-cells button { width: 100%; aspect-ratio: 1; max-height: 16px; }
.calendar-cells.single-row { grid-template-rows: auto; }
.single-row button { aspect-ratio: auto; height: 32px; max-height: none; }
.calendar-cells button:is(:focus-visible, :hover) { outline: 1px solid var(--text-color-primary); outline-offset: 1px; }
.calendar-months { margin: 7px 0 2px; color: var(--text-color-secondary); font-size: 11px; }
.calendar-months span { white-space: nowrap; }
footer, p { flex-wrap: wrap; margin-top: 9px; font-size: 12px; color: var(--text-color-secondary); }
p { margin-top: 3px; }
.legend { gap: 4px; }
.legend i { width: 11px; height: 11px; }
[data-level] { border-radius: 3px; }
.profile-activity [data-level="0"] { background: var(--profile-subtle); }
.profile-activity [data-level="1"] { background: color-mix(in srgb, var(--intensity) 24%, var(--bg-color-white)); }
.profile-activity [data-level="2"] { background: color-mix(in srgb, var(--intensity) 48%, var(--bg-color-white)); }
.profile-activity [data-level="3"] { background: color-mix(in srgb, var(--intensity) 74%, var(--bg-color-white)); }
.profile-activity [data-level="4"] { background: var(--intensity); }
</style>
