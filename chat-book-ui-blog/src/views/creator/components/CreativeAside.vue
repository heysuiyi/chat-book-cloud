<template>
    <div class="c-creator-nav">
        <div class="c-creator-nav__header">
            <UiButton class="c-creator-nav__cta" type="primary" @click="router.push('/text')">
                <UiIcon><EditPen /></UiIcon> 发布文章
            </UiButton>
        </div>
        <nav class="c-creator-nav__menu ui-menu" aria-label="创作中心">
            <template v-for="(item, index) in menus" :key="index">
                <RouterLink class="ui-menu-item c-creator-nav__item" :class="{ 'is-active': activeMenu === item.url }"
                    :to="item.url" v-if="!item.children" @click="$emit('close')">
                    <UiIcon class="c-creator-nav__icon">
                        <component :is="item.icon"/>
                    </UiIcon>
                    <span>{{ item.name }}</span>
                </RouterLink>
            </template>
        </nav>
    </div>
</template>

<script setup>
import UiButton from '@/components/ui/UiButton.vue';
import { UiIcon } from '@/components/ui/primitives.js';
import {computed, markRaw, reactive} from 'vue';
import {useRoute} from 'vue-router';
import { House as HomeFilled, Monitor, PenLine as EditPen, Files as DocumentCopy, WandSparkles as MagicStick } from '@/components/ui/icons.js';
import router from "@/router/index.js";

const route = useRoute();

const menus = reactive([
    {url: '/creative', name: '数据统计', icon: markRaw(HomeFilled)},
    {url: '/creative/content', name: '内容管理', icon: markRaw(Monitor)},
    {url: '/creative/drafts', name: '草稿箱', icon: markRaw(DocumentCopy)},
    {url: '/creative/agent', name: 'AI 创作', icon: markRaw(MagicStick)},
]);

const activeMenu = computed(() => (
    route.path.startsWith('/creative/agent') ? '/creative/agent' : route.path
));

</script>
