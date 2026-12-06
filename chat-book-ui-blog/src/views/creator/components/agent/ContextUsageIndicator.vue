<template>
    <span v-if="usage" class="context-usage" :data-level="level">
        <span class="context-ring" tabindex="0" :aria-describedby="tooltipId" aria-label="上下文窗口" role="img">
            <svg viewBox="0 0 20 20" aria-hidden="true">
                <circle class="context-ring-track" cx="10" cy="10" r="7" />
                <circle v-if="ratio !== null" class="context-ring-fill" cx="10" cy="10" r="7"
                    pathLength="100" :stroke-dasharray="`${ratio * 100} 100`" transform="rotate(-90 10 10)" />
            </svg>
        </span>
        <span :id="tooltipId" role="tooltip" class="context-tooltip">
            <span class="context-tooltip-heading">上下文窗口</span>
            <span v-if="ratio !== null" class="context-tooltip-percent">{{ percent }} 已用</span>
            <strong v-if="ratio !== null">已用 {{ format(usage.inputTokens) }}，共 {{ format(usage.windowTokens) }} tokens</strong>
            <span v-else>已用 {{ format(usage.inputTokens) }} tokens · 上限未知</span>
        </span>
    </span>
</template>

<script setup>
import { computed, useId } from 'vue';

const props = defineProps({ usage: { type: Object, default: null } });
const tooltipId = useId();
const ratio = computed(() => props.usage?.windowTokens
    ? Math.min(1, props.usage.inputTokens / props.usage.windowTokens) : null);
const percent = computed(() => ratio.value > 0 && ratio.value < 0.01 ? '<1%' : `${Math.round(ratio.value * 100)}%`);
const level = computed(() => ratio.value >= 0.95 ? 'critical' : ratio.value >= 0.8 ? 'warning' : 'normal');
const compactTokens = new Intl.NumberFormat('en', { notation: 'compact', maximumSignificantDigits: 3 });
const format = tokens => compactTokens.format(tokens).toLowerCase();
</script>

<style scoped>
.context-usage {
    --context-accent: var(--color-primary);
    position: relative; display: inline-flex; flex: 0 0 auto; align-items: center;
    color: var(--text-color-secondary);
}
.context-usage[data-level="warning"] { --context-accent: var(--color-warning, #b7791f); }
.context-usage[data-level="critical"] { --context-accent: var(--color-danger); }
.context-ring {
    display: inline-grid; place-items: center; width: 28px; height: 32px; border-radius: 8px;
}
.context-ring:focus-visible { outline: 2px solid var(--color-primary); outline-offset: 1px; }
.context-ring svg { width: 18px; height: 18px; fill: none; stroke-width: 2.5; }
.context-ring-track { stroke: currentColor; opacity: .36; }
.context-ring-fill { stroke: var(--context-accent); stroke-linecap: round; }
.context-tooltip {
    position: absolute; z-index: 6; inset-block-end: calc(100% + 4px); left: 50%; translate: -50% 0;
    display: grid; gap: .15rem; width: max-content; max-width: min(15rem, 75vw); padding: .5rem .75rem;
    border: 1px solid var(--border-color-base); border-radius: 14px;
    background: var(--bg-color-white); box-shadow: var(--box-shadow-hover); color: var(--text-color-primary);
    font-size: .78rem; line-height: 1.4; text-align: center; overflow-wrap: anywhere;
    visibility: hidden;
}
.context-tooltip::after { content: ''; position: absolute; inset: 100% 0 auto; height: 4px; }
.context-usage:hover .context-tooltip, .context-usage:focus-within .context-tooltip { visibility: visible; }
.context-tooltip-heading, .context-tooltip-percent { color: var(--text-color-secondary); }
</style>
