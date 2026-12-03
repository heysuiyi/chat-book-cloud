<template>
  <div class="tiptap-toolbar" v-if="editor">
    <!-- Group 0: TOC Toggle -->
    <div class="toolbar-group">
      <UiTooltip :content="tocVisible ? '隐藏大纲' : '显示大纲'" placement="bottom">
        <button class="toolbar-btn" :class="{ 'is-active': tocVisible }" @click="$emit('toggle-toc')">
          <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor"><path :d="icons.toc" /></svg>
        </button>
      </UiTooltip>
    </div>

    <div class="divider"></div>

    <!-- Group 1: History -->
    <div class="toolbar-group">
      <UiTooltip content="撤销 (Ctrl+Z)" placement="bottom">
        <button class="toolbar-btn" @click="editor.chain().focus().undo().run()" :disabled="!editor.can().undo()">
          <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor"><path :d="icons.undo" /></svg>
        </button>
      </UiTooltip>
      <UiTooltip content="重做 (Ctrl+Shift+Z)" placement="bottom">
        <button class="toolbar-btn" @click="editor.chain().focus().redo().run()" :disabled="!editor.can().redo()">
          <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor"><path :d="icons.redo" /></svg>
        </button>
      </UiTooltip>
      <UiTooltip content="清除格式" placement="bottom">
        <button class="toolbar-btn" @click="editor.chain().focus().unsetAllMarks().clearNodes().run()">
          <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor"><path :d="icons.clear" /></svg>
        </button>
      </UiTooltip>
    </div>

    <div class="divider"></div>

    <!-- Group 2: Headings & Font -->
    <div class="toolbar-group">
      <UiDropdown @command="handleHeading">
        <button class="toolbar-btn dropdown-btn" :class="{ 'is-active': editor.isActive('heading') }">
          <span class="btn-text">{{ currentHeadingLabel }}</span>
          <UiIcon class="ui-icon--right"><ArrowDown /></UiIcon>
        </button>
        <template #dropdown>
          <div class="ui-dropdown-menu">
            <UiDropdownItem command="p" :class="{ 'is-active': editor.isActive('paragraph') }">正文 (Paragraph)</UiDropdownItem>
            <UiDropdownItem command="1" :class="{ 'is-active': editor.isActive('heading', { level: 1 }) }"><h1>标题 1</h1></UiDropdownItem>
            <UiDropdownItem command="2" :class="{ 'is-active': editor.isActive('heading', { level: 2 }) }"><h2>标题 2</h2></UiDropdownItem>
            <UiDropdownItem command="3" :class="{ 'is-active': editor.isActive('heading', { level: 3 }) }"><h3>标题 3</h3></UiDropdownItem>
            <UiDropdownItem command="4" :class="{ 'is-active': editor.isActive('heading', { level: 4 }) }"><h4>标题 4</h4></UiDropdownItem>
            <UiDropdownItem command="5" :class="{ 'is-active': editor.isActive('heading', { level: 5 }) }"><h5>标题 5</h5></UiDropdownItem>
            <UiDropdownItem command="6" :class="{ 'is-active': editor.isActive('heading', { level: 6 }) }"><h6>标题 6</h6></UiDropdownItem>
          </div>
        </template>
      </UiDropdown>
    </div>

    <div class="divider"></div>

    <!-- Group 3: Text Style -->
    <div class="toolbar-group">
      <UiTooltip content="加粗 (Ctrl+B)" placement="bottom">
        <button class="toolbar-btn" :class="{ 'is-active': editor.isActive('bold') }" @click="editor.chain().focus().toggleBold().run()">
          <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor"><path :d="icons.bold" /></svg>
        </button>
      </UiTooltip>
      <UiTooltip content="斜体 (Ctrl+I)" placement="bottom">
        <button class="toolbar-btn" :class="{ 'is-active': editor.isActive('italic') }" @click="editor.chain().focus().toggleItalic().run()">
          <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor"><path :d="icons.italic" /></svg>
        </button>
      </UiTooltip>
      <UiTooltip content="下划线(Ctrl+U)" placement="bottom">
        <button class="toolbar-btn" :class="{ 'is-active': editor.isActive('underline') }" @click="editor.chain().focus().toggleUnderline().run()">
          <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor"><path :d="icons.underline" /></svg>
        </button>
      </UiTooltip>
      <UiTooltip content="删除线" placement="bottom">
        <button class="toolbar-btn" :class="{ 'is-active': editor.isActive('strike') }" @click="editor.chain().focus().toggleStrike().run()">
          <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor"><path :d="icons.strike" /></svg>
        </button>
      </UiTooltip>
      
      <!-- Color Pickers -->
      <div class="color-picker-wrapper">
        <UiTooltip content="字体颜色" placement="bottom">
          <div class="color-btn">
             <UiColorPicker v-model="textColor" label="字体颜色" show-alpha @change="setTextColor" />
          </div>
        </UiTooltip>
      </div>
      <div class="color-picker-wrapper">
        <UiTooltip content="背景高亮" placement="bottom">
           <div class="color-btn">
             <UiColorPicker v-model="highlightColor" label="背景高亮" show-alpha @change="setHighlightColor" />
           </div>
        </UiTooltip>
      </div>
    </div>

    <div class="divider"></div>

    <!-- Group 4: Alignment & Lists -->
    <div class="toolbar-group">
       <UiDropdown @command="handleAlign">
        <button class="toolbar-btn dropdown-btn">
          <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor"><path :d="currentAlignIcon" /></svg>
          <UiIcon class="ui-icon--right"><ArrowDown /></UiIcon>
        </button>
        <template #dropdown>
          <div class="ui-dropdown-menu">
            <UiDropdownItem command="left" :class="{ 'is-active': editor.isActive({ textAlign: 'left' }) }">
               <div class="flex-row">
                 <svg viewBox="0 0 24 24" width="14" height="14" fill="currentColor"><path :d="icons.alignLeft" /></svg> 左对齐               </div>
            </UiDropdownItem>
            <UiDropdownItem command="center" :class="{ 'is-active': editor.isActive({ textAlign: 'center' }) }">
               <div class="flex-row">
                 <svg viewBox="0 0 24 24" width="14" height="14" fill="currentColor"><path :d="icons.alignCenter" /></svg> 居中对齐
               </div>
            </UiDropdownItem>
            <UiDropdownItem command="right" :class="{ 'is-active': editor.isActive({ textAlign: 'right' }) }">
               <div class="flex-row">
                 <svg viewBox="0 0 24 24" width="14" height="14" fill="currentColor"><path :d="icons.alignRight" /></svg> 右对齐               </div>
            </UiDropdownItem>
            <UiDropdownItem command="justify" :class="{ 'is-active': editor.isActive({ textAlign: 'justify' }) }">
               <div class="flex-row">
                 <svg viewBox="0 0 24 24" width="14" height="14" fill="currentColor"><path :d="icons.alignJustify" /></svg> 两端对齐
               </div>
            </UiDropdownItem>
          </div>
        </template>
      </UiDropdown>

      <UiTooltip content="无序列表" placement="bottom">
        <button class="toolbar-btn" :class="{ 'is-active': editor.isActive('bulletList') }" @click="editor.chain().focus().toggleBulletList().run()">
          <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor"><path :d="icons.bulletList" /></svg>
        </button>
      </UiTooltip>
      <UiTooltip content="有序列表" placement="bottom">
        <button class="toolbar-btn" :class="{ 'is-active': editor.isActive('orderedList') }" @click="editor.chain().focus().toggleOrderedList().run()">
          <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor"><path :d="icons.orderedList" /></svg>
        </button>
      </UiTooltip>
      <UiTooltip content="任务列表" placement="bottom">
        <button class="toolbar-btn" :class="{ 'is-active': editor.isActive('taskList') }" @click="editor.chain().focus().toggleTaskList().run()">
          <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor"><path :d="icons.taskList" /></svg>
        </button>
      </UiTooltip>
    </div>

    <div class="divider"></div>

    <!-- Group 5: Insert -->
    <div class="toolbar-group">
      <UiTooltip content="引用" placement="bottom">
        <button class="toolbar-btn" :class="{ 'is-active': editor.isActive('blockquote') }" @click="editor.chain().focus().toggleBlockquote().run()">
          <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor"><path :d="icons.blockquote" /></svg>
        </button>
      </UiTooltip>
      <UiTooltip content="代码块" placement="bottom">
        <button class="toolbar-btn" :class="{ 'is-active': editor.isActive('codeBlock') }" @click="editor.chain().focus().toggleCodeBlock().run()">
          <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor"><path :d="icons.codeBlock" /></svg>
        </button>
      </UiTooltip>
      <UiTooltip content="分割线" placement="bottom">
        <button class="toolbar-btn" @click="editor.chain().focus().setHorizontalRule().run()">
          <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor"><path :d="icons.horizontalRule" /></svg>
        </button>
      </UiTooltip>
      <UiTooltip content="插入图片" placement="bottom">
        <button class="toolbar-btn" @click="triggerImageUpload">
          <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor"><path :d="icons.image" /></svg>
        </button>
      </UiTooltip>
      <input type="file" ref="fileInput" style="display: none" accept="image/*" @change="handleImageUpload">
    </div>

    <div class="divider"></div>

    <div class="toolbar-group">
      <UiTooltip :content="spellcheckTooltip" placement="bottom">
        <button
          class="toolbar-btn toolbar-toggle-btn"
          :class="{ 'is-active': spellcheckEnabled }"
          @click="$emit('toggle-spellcheck')">
          <span class="toolbar-token">ABC</span>
          <span class="btn-text">拼写</span>
        </button>
      </UiTooltip>
    </div>
  </div>
</template>

<script setup>
import UiColorPicker from '@/components/ui/UiColorPicker.vue';
import UiDropdown from '@/components/ui/UiDropdown.vue';
import UiDropdownItem from '@/components/ui/UiDropdownItem.vue';
import { UiIcon, UiTooltip } from '@/components/ui/primitives.js';
import { ref, computed, watch } from 'vue';
import { notify } from '@/utils/feedback.js';
import { uploadFile } from '@/views/article/_domain/article.js';
import { ArrowDown } from '@/components/ui/icons.js';
import { icons } from './icons.js';

const props = defineProps({
  editor: {
    type: Object,
    required: true,
  },
  tocVisible: {
    type: Boolean,
    default: true
  },
  spellcheckEnabled: {
    type: Boolean,
    default: false
  }
});

defineEmits(['toggle-toc', 'toggle-spellcheck']);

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

const currentHeadingLabel = computed(() => {
  if (props.editor.isActive('heading', { level: 1 })) return 'H1';
  if (props.editor.isActive('heading', { level: 2 })) return 'H2';
  if (props.editor.isActive('heading', { level: 3 })) return 'H3';
  if (props.editor.isActive('heading', { level: 4 })) return 'H4';
  if (props.editor.isActive('heading', { level: 5 })) return 'H5';
  if (props.editor.isActive('heading', { level: 6 })) return 'H6';
  return '正文';
});

const currentAlignIcon = computed(() => {
  if (props.editor.isActive({ textAlign: 'center' })) return icons.alignCenter;
  if (props.editor.isActive({ textAlign: 'right' })) return icons.alignRight;
  if (props.editor.isActive({ textAlign: 'justify' })) return icons.alignJustify;
  return icons.alignLeft;
});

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
    props.editor.chain().focus().toggleHighlight({ color: color }).run();
  } else {
    props.editor.chain().focus().unsetHighlight().run();
  }
};

const triggerImageUpload = () => {
  fileInput.value.click();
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
