import { defineComponent, h } from 'vue';

export const UiIcon = defineComponent({
    props: { size: [Number, String] },
    setup(props, { slots }) {
        return () => h('span', {
            class: 'ui-icon',
            'aria-hidden': 'true',
            style: props.size ? { fontSize: typeof props.size === 'number' ? `${props.size}px` : props.size } : undefined,
        }, slots.default?.());
    },
});

export const UiTag = defineComponent({
    props: { color: String, closable: Boolean, effect: String, size: String },
    emits: ['close'],
    setup(props, { slots, emit }) {
        return () => h('span', {
            class: ['ui-tag', { 'is-dark': props.effect === 'dark' }],
            style: props.color ? { '--tag-color': props.color } : undefined,
        }, [
            slots.default?.(),
            props.closable && h('button', { type: 'button', class: 'ui-close', 'aria-label': '移除标签',
                onClick: event => { event.stopPropagation(); emit('close'); } }, '×'),
        ]);
    },
});

export const UiSkeleton = defineComponent({
    props: { rows: { type: Number, default: 3 }, animated: Boolean },
    setup(props) {
        return () => h('div', { class: ['ui-skeleton', { 'is-animated': props.animated }], 'aria-hidden': 'true' },
            Array.from({ length: props.rows }, (_, index) => h('span', { key: index, class: 'ui-skeleton-item' })));
    },
});
