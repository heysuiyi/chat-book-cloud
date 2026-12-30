<template>
  <div v-if="editor" class="format-strip">
    <button v-if="overflow" :disabled="!canScrollBack" class="scroll-action previous" type="button" title="前面的格式" aria-label="前面的格式"
        @click="scrollFormats(-1)"><ChevronLeft aria-hidden="true" /></button>
    <div ref="formats" class="tiptap-toolbar" role="group" aria-label="正文格式"
        :class="{ 'is-paged': overflow }" :style="{ '--visible-actions': visibleActions }" @scroll="updateScrollButtons">
      <div class="toolbar-group">
        <button type="button" class="toolbar-btn" aria-label="撤销" title="撤销 (Ctrl+Z)" :disabled="!editor.can().undo()"
            @mousedown.prevent @click="chain().undo().run()"><Undo aria-hidden="true" /></button>
        <button type="button" class="toolbar-btn" aria-label="重做" title="重做 (Ctrl+Shift+Z)" :disabled="!editor.can().redo()"
            @mousedown.prevent @click="chain().redo().run()"><Redo aria-hidden="true" /></button>
        <button type="button" class="toolbar-btn" aria-label="清除格式" title="清除格式"
            @mousedown.prevent @click="chain().unsetAllMarks().clearNodes().run()"><Eraser aria-hidden="true" /></button>
      </div>
      <div class="toolbar-group">
        <UiDropdown @command="handleHeading">
          <button type="button" class="toolbar-btn dropdown-btn" :aria-label="'段落样式，当前为' + currentHeadingLabel"
              title="段落样式" :class="{ 'is-active': editor.isActive('heading') }">
            <Pilcrow v-if="currentHeadingLabel === '段落'" aria-hidden="true" />
            <span v-else>{{ currentHeadingLabel }}</span>
            <ChevronDown class="caret" aria-hidden="true" />
          </button>
          <template #dropdown>
            <div class="ui-dropdown-menu">
              <UiDropdownItem command="p" :class="{ 'is-active': editor.isActive('paragraph') }">段落</UiDropdownItem>
              <UiDropdownItem v-for="level in 6" :key="level" :command="String(level)"
                  :class="{ 'is-active': editor.isActive('heading', { level }) }">标题 {{ level }}</UiDropdownItem>
            </div>
          </template>
        </UiDropdown>
      </div>
      <div class="toolbar-group" v-for="(group, section) in formatsByGroup" :key="section">
        <UiDropdown v-if="section === 'lists'" @command="handleAlign">
          <button type="button" class="toolbar-btn dropdown-btn" aria-label="对齐方式" title="对齐方式">
            <component :is="currentAlignIcon" aria-hidden="true" /><ChevronDown class="caret" aria-hidden="true" />
          </button>
          <template #dropdown>
            <div class="ui-dropdown-menu">
              <UiDropdownItem v-for="item in alignments" :key="item.key" :command="item.key"
                  :class="{ 'is-active': editor.isActive({ textAlign: item.key }) }">
                <component :is="item.icon" :size="16" aria-hidden="true" />{{ item.label }}
              </UiDropdownItem>
            </div>
          </template>
        </UiDropdown>
        <button v-for="action in group" :key="action.label" type="button" class="toolbar-btn"
            :aria-label="action.label" :title="action.shortcut ? action.label + ' (' + action.shortcut + ')' : action.label"
            :aria-pressed="action.key ? editor.isActive(action.key) : undefined" @mousedown.prevent @click="action.run">
          <component :is="action.icon" aria-hidden="true" />
        </button>
        <template v-if="section === 'text'">
          <UiColorPicker v-model="textColor" label="字体颜色" show-alpha @change="setTextColor">
            <TextColor aria-hidden="true" />
          </UiColorPicker>
          <UiColorPicker v-model="highlightColor" label="背景高亮" show-alpha @change="setHighlightColor">
            <Highlighter aria-hidden="true" />
          </UiColorPicker>
        </template>
      </div>
      <div class="toolbar-group">
        <button type="button" class="toolbar-btn" :aria-label="spellcheckTooltip" :title="spellcheckTooltip"
            :aria-pressed="spellcheckEnabled" @mousedown.prevent @click="$emit('toggle-spellcheck')">
          <Spell aria-hidden="true" />
        </button>
      </div>
      <input type="file" ref="fileInput" hidden accept="image/*" @change="handleImageUpload">
    </div>
    <button v-if="overflow" :disabled="!canScrollForward" class="scroll-action next" type="button" title="更多格式" aria-label="更多格式"
        @click="scrollFormats(1)"><ChevronRight aria-hidden="true" /></button>
  </div>
</template>

<script setup>
import UiColorPicker from '@/components/ui/UiColorPicker.vue';
import UiDropdown from '@/components/ui/UiDropdown.vue';
import UiDropdownItem from '@/components/ui/UiDropdownItem.vue';
import { ref, computed, watch, nextTick } from 'vue';
import Pilcrow from '@lucide/vue/dist/esm/icons/pilcrow.mjs';
import ChevronLeft from '@lucide/vue/dist/esm/icons/chevron-left.mjs';
import ChevronRight from '@lucide/vue/dist/esm/icons/chevron-right.mjs';
import { notify } from '@/utils/feedback.js';
import { uploadFile } from '@/views/article/_domain/article.js';
import Undo from '@lucide/vue/dist/esm/icons/undo-2.mjs';
import Redo from '@lucide/vue/dist/esm/icons/redo-2.mjs';
import Eraser from '@lucide/vue/dist/esm/icons/eraser.mjs';
import Bold from '@lucide/vue/dist/esm/icons/letter-b.mjs';
import Italic from '@lucide/vue/dist/esm/icons/italic.mjs';
import Underline from '@lucide/vue/dist/esm/icons/underline.mjs';
import Strike from '@lucide/vue/dist/esm/icons/strikethrough.mjs';
import TextColor from '@lucide/vue/dist/esm/icons/baseline.mjs';
import Highlighter from '@lucide/vue/dist/esm/icons/highlighter.mjs';
import Left from '@lucide/vue/dist/esm/icons/text-align-start.mjs';
import Center from '@lucide/vue/dist/esm/icons/text-align-center.mjs';
import Right from '@lucide/vue/dist/esm/icons/text-align-end.mjs';
import Justify from '@lucide/vue/dist/esm/icons/text-align-justify.mjs';
import List from '@lucide/vue/dist/esm/icons/list.mjs';
import Ordered from '@lucide/vue/dist/esm/icons/list-ordered.mjs';
import Tasks from '@lucide/vue/dist/esm/icons/list-checks.mjs';
import Quote from '@lucide/vue/dist/esm/icons/quote.mjs';
import Code from '@lucide/vue/dist/esm/icons/square-code.mjs';
import Rule from '@lucide/vue/dist/esm/icons/minus.mjs';
import Image from '@lucide/vue/dist/esm/icons/image.mjs';
import Spell from '@lucide/vue/dist/esm/icons/spell-check.mjs';
import ChevronDown from '@lucide/vue/dist/esm/icons/chevron-down.mjs';

const props = defineProps({
  editor: {
    type: Object,
    required: true,
  },
  spellcheckEnabled: {
    type: Boolean,
    default: false
  }
});

defineEmits(['toggle-spellcheck']);

const formats = ref(null);
const overflow = ref(false);
const canScrollBack = ref(false);
const canScrollForward = ref(false);
const visibleActions = ref(null);

function updateScrollButtons() {
  const strip = formats.value;
  if (!strip) return;
  canScrollBack.value = strip.scrollLeft > 1;
  canScrollForward.value = strip.scrollWidth - strip.clientWidth - strip.scrollLeft > 1;
}

function scrollFormats(direction) {
  const strip = formats.value;
  strip.scrollBy({ left: direction * strip.clientWidth, behavior: 'smooth' });
}

watch(formats, (strip, _, onCleanup) => {
  if (!strip || typeof ResizeObserver === 'undefined') return;
  const buttons = strip.querySelectorAll('.toolbar-btn');
  const observer = new ResizeObserver(() => {
    // 以整颗按钮为一列。仅在放不下时为两侧翻页按钮预留空间。
    const size = buttons[0]?.offsetHeight;
    const width = strip.parentElement?.clientWidth;
    if (!size || !width) return;
    const step = size + 2;
    overflow.value = width < buttons.length * step;
    visibleActions.value = overflow.value ? Math.max(1, Math.floor((width - 2 * size) / step)) : null;
    nextTick(updateScrollButtons);
  });
  observer.observe(strip.parentElement);
  onCleanup(() => observer.disconnect());
});

const fileInput = ref(null);
const textColor = ref('#000000');
const highlightColor = ref('#FFFFFF');

// Update colors when selection changes
watch(() => props.editor.state.selection, () => {
  const textStyle = props.editor.getAttributes('textStyle');
  const highlight = props.editor.getAttributes('highlight');
  textColor.value = textStyle.color || '#000000';
  highlightColor.value = highlight.color || '#FFFFFF';
});

const formatsByGroup = {
  text: [
    { label: '加粗', key: 'bold', icon: Bold, shortcut: 'Ctrl+B', run: () => chain().toggleBold().run() },
    { label: '斜体', key: 'italic', icon: Italic, shortcut: 'Ctrl+I', run: () => chain().toggleItalic().run() },
    { label: '下划线', key: 'underline', icon: Underline, shortcut: 'Ctrl+U', run: () => chain().toggleUnderline().run() },
    { label: '删除线', key: 'strike', icon: Strike, run: () => chain().toggleStrike().run() }
  ],
  lists: [
    { label: '无序列表', key: 'bulletList', icon: List, run: () => chain().toggleBulletList().run() },
    { label: '有序列表', key: 'orderedList', icon: Ordered, run: () => chain().toggleOrderedList().run() },
    { label: '任务列表', key: 'taskList', icon: Tasks, run: () => chain().toggleTaskList().run() }
  ],
  blocks: [
    { label: '引用', key: 'blockquote', icon: Quote, run: () => chain().toggleBlockquote().run() },
    { label: '代码块', key: 'codeBlock', icon: Code, run: () => chain().toggleCodeBlock().run() },
    { label: '分割线', icon: Rule, run: () => chain().setHorizontalRule().run() },
    { label: '插入图片', icon: Image, run: () => fileInput.value.click() }
  ]
};
const chain = () => props.editor.chain().focus();
const alignments = [
  { key: 'left', label: '左对齐', icon: Left },
  { key: 'center', label: '居中对齐', icon: Center },
  { key: 'right', label: '右对齐', icon: Right },
  { key: 'justify', label: '两端对齐', icon: Justify }
];
const currentHeadingLabel = computed(() => {
  for (let level = 1; level <= 6; level++) {
    if (props.editor.isActive('heading', { level })) return 'H' + level;
  }
  return '段落';
});

const currentAlignIcon = computed(() => alignments.find(({ key }) => props.editor.isActive({ textAlign: key }))?.icon ?? Left);

const spellcheckTooltip = computed(() => (
  props.spellcheckEnabled ? '关闭拼写检查' : '开启拼写检查'
));

const handleHeading = (command) => {
  if (command === 'p') {
    props.editor.chain().focus().setParagraph().run();
  } else {
    props.editor.chain().focus().toggleHeading({ level: parseInt(command) }).run();
  }
};

const handleAlign = (align) => {
  props.editor.chain().focus().setTextAlign(align).run();
};

const setTextColor = (color) => {
  if (color) {
    props.editor.chain().focus().setColor(color).run();
  } else {
    props.editor.chain().focus().unsetColor().run();
  }
};

const setHighlightColor = (color) => {
  if (color) {
    props.editor.chain().focus().setHighlight({ color }).run();
  } else {
    props.editor.chain().focus().unsetHighlight().run();
  }
};

const handleImageUpload = async (event) => {
  const file = event.target.files[0];
  if (!file) return;

  if (file.size > 10 * 1024 * 1024) {
    notify.error('图片大小不能超过 10MB');
    return;
  }

  try {
    notify.info('正在上传图片...');
    const res = await uploadFile(file);
    if (res && res.url) {
      props.editor.chain().focus().setImage({ src: res.url }).run();
      notify.success('图片上传成功');
    } else {
      notify.error('图片上传失败');
    }
  } catch (error) {
    console.error('Upload error:', error);
    notify.error('图片上传出错');
  } finally {
    event.target.value = '';
  }
};
</script>

<style scoped>
.format-strip { display: flex; align-items: center; }
.tiptap-toolbar {
  flex: 1;
  min-width: 0;
  display: grid;
  grid-auto-flow: column;
  grid-auto-columns: calc(100% / var(--visible-actions, 1));
  align-items: center;
  overflow-x: auto;
  overscroll-behavior-inline: contain;
  scroll-snap-type: x mandatory;
  scrollbar-width: none;
}
.tiptap-toolbar:not(.is-paged) {
  grid-auto-columns: calc(var(--canvas-action-size, 32px) + 2px);
}
.toolbar-group { display: contents; }
.toolbar-group > * {
  justify-content: center;
  scroll-snap-align: start;
}
.toolbar-group :deep(.ui-dropdown__trigger) { width: 100%; }
.format-strip :deep(.toolbar-btn), .scroll-action {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 3px;
  flex: none;
  width: var(--canvas-action-size, 32px);
  height: var(--canvas-action-size, 32px);
  padding: 0;
  border: 0;
  border-radius: 7px;
  color: var(--text-color-regular);
  background: transparent;
  cursor: pointer;
  font: inherit;
  font-size: 13px;
}
.format-strip .toolbar-btn.dropdown-btn { gap: 0; font-size: 12px; font-weight: 600; }
.toolbar-group :deep(.toolbar-btn) { width: 100%; }
.format-strip :deep(svg) { width: 17px; height: 17px; stroke-width: 1.8; }
.format-strip .caret { width: 12px; height: 12px; }
.format-strip :deep(button:enabled:hover) {
  background: var(--workspace-hover);
  color: var(--text-color-primary);
}
.format-strip :deep(button:is(.is-active, [aria-pressed="true"], [aria-expanded="true"])) {
  background: var(--workspace-selection);
  color: var(--color-primary-active);
}
.format-strip :deep(button:focus-visible) { outline: 2px solid var(--color-primary); outline-offset: -2px; }
.format-strip :deep(button:disabled) { opacity: .4; cursor: default; }
.scroll-action { color: var(--text-color-secondary); }
</style>
