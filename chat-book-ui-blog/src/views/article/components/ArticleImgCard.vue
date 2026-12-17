<template>
    <div class="post-card c-article-card-shell">
        <div class="post-picture" @click='openArticle(post.id)'>
            <UiImage :src="post.cover" fit="cover" />
        </div>
        <div class="post-context">
            <div class="post-header" @click="openArticle(post.id)">
                <h4 class="post-title">{{ post.title }}</h4>
            </div>
            <div class="post-summary" @click="openArticle(post.id)">
                <span class="ui-text--truncate">{{ post.abstractText }}</span>
            </div>
            <div class="post-footer">
                <div class="post-meta" @click="openArticle(post.id)">
                    <UiAvatar class="userInfo-avatar" :src="post.authorAvatar" size="small" />
                    <div class="meta-details">
                        <span class="userInfo"><b>{{ post.userName }}</b></span>
                        <span class="userInfo">{{ post.createTime }}</span>
                        <span class="userInfo">
                            <UiIcon class="ui-icon-img">
                                <View />
                            </UiIcon>
                            {{ post.viewCount }}
                        </span>
                        <span class="userInfo">
                            <UiIcon class="ui-icon-img">
                                <ChatDotSquare />
                            </UiIcon>
                            {{ post.commentCount }}
                        </span>
                        <span class="userInfo">
                            <UiIcon class="ui-icon-img">
                                <Star />
                            </UiIcon>
                            {{ post.collectCount }}
                        </span>
                        <span class="userInfo">
                            <UiIcon class="ui-icon-img">
                                <Pointer />
                            </UiIcon>
                            {{ post.praiseCount }}
                        </span>
                    </div>
                </div>
                <div class="post-controls c-article-card-actions">
                    <button class="controls-txt c-article-card-action" @click="handleEdit(post.id)">编辑</button>
                    <button class="controls-txt c-article-card-action c-article-card-action--danger">删除</button>
                </div>
            </div>
        </div>
    </div>
</template>


<script setup>
import UiAvatar from '@/components/ui/UiAvatar.vue';
import UiImage from '@/components/ui/UiImage.vue';
import { UiIcon } from '@/components/ui/primitives.js';
import { MessageSquareMore as ChatDotSquare, MousePointer2 as Pointer, Star, Eye as View } from '@/components/ui/icons.js';
import router from "@/router/index.js";

defineProps({
    post: {
        type: Object,
        required: true
    }
})
const openArticle = async (id) => {
    console.log("文章id->", id)
    await router.push({ name: 'Article', params: { id } })
}
const handleEdit = async (id) => {
    await router.push({ name: 'AgentStudio', query: { articleId: id } })
}
</script>
