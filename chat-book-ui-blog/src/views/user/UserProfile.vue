<template>
    <div class="c-user-page c-user-profile">
        <div class="c-user-page__container c-user-profile__container">
            <header class="c-user-profile__hero">
                <div class="c-user-profile__heading">
                    <UiAvatar :size="64" :src="user.photo" class="c-user-profile__avatar" />
                    <div class="c-user-profile__identity">
                        <h1>{{ user.username || '用户' }}</h1>
                        <p v-if="user.profile?.trim()" class="c-user-profile__bio">{{ user.profile }}</p>
                    </div>
                    <UiButton type="primary" plain class="c-user-profile__edit-button" @click="$router.push('/profile/edit')">
                        编辑资料
                    </UiButton>
                </div>

                <dl class="c-user-profile__stats" aria-label="个人数据">
                    <div v-for="metric in metrics" :key="metric.key" class="c-user-profile__stat">
                        <dt>{{ metric.label }}</dt>
                        <dd>{{ user[metric.key] ?? 0 }}</dd>
                    </div>
                </dl>
            </header>

            <div class="c-user-profile__content">
                <section class="c-user-profile__panel c-user-profile__articles" aria-labelledby="profile-articles-title">
                    <h2 id="profile-articles-title">我的文章</h2>
                    <UiRequestState v-if="loading" state="loading" message="正在加载文章…" />
                    <ul v-else-if="posts.length" class="activity-list" aria-labelledby="profile-articles-title">
                        <ArticleListCard v-for="post in posts" :key="post.id" :post="post" heading="h3" />
                    </ul>
                    <UiRequestState v-else message="暂无文章" />
                </section>

                <section class="c-user-profile__panel c-user-profile__themes" aria-labelledby="profile-themes-title">
                    <h2 id="profile-themes-title">主题风格</h2>
                    <div class="c-user-profile__theme-list">
                        <button v-for="option in themeOptions" :key="option.id" type="button"
                            class="c-user-profile__theme" :aria-pressed="siteTheme === option.id"
                            @click="setSiteTheme(option.id)">
                            <span class="c-user-profile__swatch" :style="{ background: option.preview, color: option.accent }"
                                aria-hidden="true"></span>
                            <span class="c-user-profile__theme-copy">
                                <strong>{{ option.name }}</strong>
                                <span>{{ option.description }}</span>
                            </span>
                            <Check v-if="siteTheme === option.id" class="c-user-profile__theme-check" aria-hidden="true" />
                        </button>
                    </div>
                </section>
            </div>
        </div>
    </div>
</template>

<script setup>
import { onMounted } from 'vue';
import UiAvatar from '@/components/ui/UiAvatar.vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiRequestState from '@/components/ui/UiRequestState.vue';
import { Check } from '@/components/ui/icons.js';
import ArticleListCard from '@/views/article/components/ArticleListCard.vue';
import { useSiteTheme } from '@/composables/useSiteTheme.js';
import { useProfileLogic } from './Profile/_hooks/useProfileLogic.js';

const metrics = [
    { key: 'articleCount', label: '文章' },
    { key: 'fansCount', label: '粉丝' },
    { key: 'followCount', label: '关注' },
    { key: 'praiseCount', label: '获赞' },
    { key: 'viewCount', label: '阅读' }
];
const { user, posts, loading, fetchUserData, fetchUserPosts } = useProfileLogic();
const { siteTheme, themeOptions, setSiteTheme } = useSiteTheme();

onMounted(() => Promise.all([fetchUserData(), fetchUserPosts()]));
</script>
