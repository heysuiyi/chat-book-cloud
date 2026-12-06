<template>
    <div class="creator-dashboard">
        <div class="charts">
            <section class="panel trend" aria-labelledby="creator-trend-title">
                <header class="panel-header">
                    <div>
                        <h2 id="creator-trend-title">文章创建趋势</h2>
                        <p>当前已发布文章，按创建日期统计</p>
                    </div>
                    <div class="range" role="group" aria-label="趋势时间范围">
                        <button v-for="days in ranges" :key="days" type="button"
                            :aria-pressed="range === days" @click="selectRange(days)">
                            近 {{ days }} 天
                        </button>
                    </div>
                </header>
                <div class="chart-summary">
                    <strong>{{ formatNumber(periodTotal) }}</strong><span>篇</span>
                    <span v-if="selectedPoint" class="point-detail">
                        {{ shortDate(selectedPoint.date) }} · {{ formatNumber(selectedPoint.articleCount) }} 篇
                    </span>
                    <span v-else class="point-detail">
                        {{ shortDate(points[0].date) }} – {{ shortDate(points.at(-1).date) }}
                    </span>
                </div>
                <div class="chart">
                    <div class="ticks" aria-hidden="true">
                        <span v-for="tick in ticks" :key="tick">{{ formatNumber(tick) }}</span>
                    </div>
                    <div class="plot" @mouseleave="hoveredIndex = null">
                        <div class="grid-lines" aria-hidden="true">
                            <span v-for="tick in ticks" :key="tick" />
                        </div>
                        <div class="columns">
                            <button v-for="(point, index) in points" :key="point.date"
                                :ref="element => pointButtons[index] = element"
                                class="column" :class="{ active: activeIndex === index }"
                                type="button" :tabindex="focusIndex === index ? 0 : -1"
                                :aria-label="`${point.date}，${point.articleCount} 篇`"
                                @mouseenter="hoveredIndex = index" @focus="selectPoint(index)"
                                @click="selectPoint(index)" @keydown="moveFocus($event, index)">
                                <span class="bar" :style="{ height: (point.articleCount / ticks[0] * 100) + '%' }" />
                            </button>
                        </div>
                    </div>
                    <div class="days" aria-hidden="true">
                        <span v-for="index in dateLabelIndices" :key="index"
                            :style="{ left: ((index + 0.5) / points.length * 100) + '%' }">
                            {{ shortDate(points[index].date) }}
                        </span>
                    </div>
                </div>
            </section>

            <section class="panel ranking" aria-labelledby="creator-ranking-title">
                <header class="panel-header">
                    <div>
                        <h2 id="creator-ranking-title">文章阅读排行</h2>
                        <p>按累计阅读量取前 5 篇</p>
                    </div>
                </header>
                <ol v-if="dashboard.topArticles.length" class="ranking-list" role="list">
                    <li v-for="(article, index) in dashboard.topArticles" :key="article.articleId">
                        <RouterLink class="ranking-row" :to="{ name: 'Article', params: { id: article.articleId } }">
                            <span class="rank" aria-hidden="true">{{ index + 1 }}</span>
                            <span class="ranking-title" :title="article.title">{{ article.title || '无标题' }}</span>
                            <span class="rank-track" aria-hidden="true">
                                <span :style="{ width: (article.viewCount / Math.max(1, dashboard.topArticles[0].viewCount) * 100) + '%' }" />
                            </span>
                            <span class="ranking-count" :aria-label="`${formatNumber(article.viewCount)} 次阅读`">
                                {{ formatNumber(article.viewCount) }}
                            </span>
                        </RouterLink>
                    </li>
                </ol>
                <p v-else class="ranking-empty">暂无有阅读记录的文章</p>
            </section>
        </div>
    </div>
</template>

<script setup>
import { computed, ref } from 'vue';

const props = defineProps({
    dashboard: { type: Object, required: true }
});

const ranges = [7, 30];
const range = ref(7);
const focusIndex = ref(6);
const selectedIndex = ref(null);
const hoveredIndex = ref(null);
const pointButtons = [];
const points = computed(() => props.dashboard.dailyArticles.slice(-range.value));
const periodTotal = computed(() => points.value.reduce((total, point) => total + point.articleCount, 0));
const activeIndex = computed(() => hoveredIndex.value ?? selectedIndex.value);
const selectedPoint = computed(() => points.value[activeIndex.value]);
const ticks = computed(() => {
    const maximum = Math.max(0, ...points.value.map(point => point.articleCount));
    const step = Math.max(1, Math.ceil(maximum / 4));
    return [4, 3, 2, 1, 0].map(tick => tick * step);
});
const dateLabelIndices = computed(() => {
    const last = points.value.length - 1;
    return [0, 1, 2, 3, 4].map(tick => Math.round(tick * last / 4));
});
const formatter = new Intl.NumberFormat('zh-CN');
const formatNumber = value => formatter.format(value);
const shortDate = date => {
    const [, month, day] = date.split('-');
    return `${Number(month)}/${Number(day)}`;
};

function selectRange(days) {
    range.value = days;
    focusIndex.value = points.value.length - 1;
    selectedIndex.value = null;
    hoveredIndex.value = null;
}

function selectPoint(index) {
    focusIndex.value = index;
    selectedIndex.value = index;
}

function moveFocus(event, index) {
    const nextIndex = {
        ArrowLeft: Math.max(0, index - 1),
        ArrowRight: Math.min(points.value.length - 1, index + 1),
        Home: 0,
        End: points.value.length - 1
    }[event.key];
    if (nextIndex === undefined) return;
    event.preventDefault();
    hoveredIndex.value = null;
    pointButtons[nextIndex]?.focus();
}
</script>

<style scoped>
.creator-dashboard {
    --chart-color: var(--color-primary);
    --chart-line: color-mix(in srgb, var(--text-color-primary) 12%, transparent);
}

.charts {
    display: grid;
    grid-template-columns: minmax(0, 1.5fr) minmax(0, 1fr);
    gap: var(--creator-gap);
}

.panel {
    min-width: 0;
    padding: 12px clamp(12px, 1.2vw, 16px);
    border-radius: var(--creator-panel-radius);
    background: var(--activity-card);
}

.panel-header {
    display: flex;
    justify-content: space-between;
    align-items: flex-start;
    gap: 10px;
}

.panel h2 { margin: 0; font-size: 16px; font-weight: 650; }
.panel-header p { margin: 2px 0 0; font-size: 12px; color: var(--text-color-secondary); }
.chart-summary, .chart { font-variant-numeric: tabular-nums; }

.trend { display: flex; flex-direction: column; }

.range {
    display: flex;
    padding: 3px;
    border-radius: 8px;
    background: var(--creator-row-surface);
}

.range button {
    padding: 5px 8px;
    border: 0;
    border-radius: 6px;
    background: transparent;
    color: var(--text-color-secondary);
    font: inherit;
    font-size: 12px;
    white-space: nowrap;
    cursor: pointer;
}

.range button[aria-pressed="true"] {
    color: var(--color-primary-active);
    background: var(--activity-tint);
    font-weight: 650;
}

.chart-summary {
    display: flex;
    align-items: baseline;
    gap: 6px;
    margin: 8px 0 11px;
    color: var(--text-color-secondary);
    font-size: 12px;
}

.chart-summary strong { color: var(--text-color-primary); font-size: 22px; }
.point-detail { margin-inline-start: auto; }

.chart {
    flex: 1;
    display: grid;
    grid-template-columns: auto minmax(0, 1fr);
    grid-template-rows: minmax(132px, 1fr) auto;
    column-gap: 8px;
    color: var(--text-color-secondary);
    font-size: 11px;
}

.ticks,
.grid-lines {
    display: flex;
    flex-direction: column;
    justify-content: space-between;
}

.ticks { text-align: end; line-height: 0; }
.plot { position: relative; min-width: 0; }
.grid-lines, .columns { position: absolute; inset: 0; }
.grid-lines span { border-top: 1px solid var(--chart-line); }
.columns { display: flex; }

.column {
    flex: 1 1 0;
    min-width: 0;
    display: flex;
    justify-content: center;
    align-items: flex-end;
    padding: 0;
    border: 0;
    background: transparent;
    cursor: pointer;
}

.column:hover, .column:focus-visible { background: var(--activity-hover); }
.bar { width: min(70%, 38px); border-radius: 4px 4px 0 0; background: var(--chart-color); opacity: .73; }
.column.active .bar { opacity: 1; }
.days { grid-column: 2; position: relative; height: 1.5em; margin: 7px 8px 0 0; }
.days span { position: absolute; transform: translateX(-50%); white-space: nowrap; }
.days span:first-child { transform: translateX(-20%); }
.days span:last-child { transform: translateX(-70%); }

.ranking-list { display: grid; gap: 3px; margin: 8px 0 0; padding: 0; list-style: none; }

.ranking-row {
    display: grid;
    grid-template-columns: 2ch minmax(0, 1fr) clamp(28px, 14%, 72px) auto;
    align-items: center;
    gap: 8px;
    min-height: 36px;
    padding: 6px 8px;
    border-radius: 5px;
    color: var(--text-color-primary);
    font-size: 13px;
    text-decoration: none;
}

.ranking-list li:nth-child(even) .ranking-row { background: var(--creator-row-surface); }
.ranking-list li:first-child .ranking-row,
.ranking-list .ranking-row:is(:hover, :focus-visible) { background: var(--activity-tint); }
.ranking-title { overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.rank, .ranking-count { color: var(--text-color-secondary); font-variant-numeric: tabular-nums; }
.ranking-count { min-width: 3ch; text-align: end; }
.rank-track { height: 4px; border-radius: 4px; background: var(--activity-tint); }
.rank-track span { display: block; height: 100%; border-radius: inherit; background: var(--chart-color); }
.ranking-empty { margin: 12px 0 0; padding: 12px; border-radius: 5px; background: var(--creator-row-surface); font-size: 13px; color: var(--text-color-secondary); }
.range button:focus-visible, .column:focus-visible, .ranking-row:focus-visible {
    outline: 2px solid var(--chart-color);
    outline-offset: 2px;
    z-index: 1;
}

@container (max-width: 740px) {
    .charts { grid-template-columns: minmax(0, 1fr); }
}

@container (max-width: 410px) {
    .trend .panel-header { flex-wrap: wrap; }
}
</style>
