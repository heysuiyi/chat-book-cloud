<template>
    <main class="c-auth-page">
        <div class="c-auth-page__background">
            <div class="c-auth-page__shape c-auth-page__shape--violet"></div>
            <div class="c-auth-page__shape c-auth-page__shape--cyan"></div>
            <div class="c-auth-page__shape c-auth-page__shape--pink"></div>
        </div>
        <div class="c-auth-layout" :class="{ 'right-panel-active': isSignUpPanelActive }">
            <div class="c-auth-layout__form c-auth-layout__form--sign-up">
                <form class="c-auth-layout__form-inner" @submit.prevent="handleSignUp().then(success => success && togglePanel(false))">
                    <h1 class="c-auth-layout__title">创建账户</h1>
                    <GoogleSignInButton v-if="googleEnabled" @click="handleGoogleLogin" />
                    <span class="c-auth-caption">使用邮箱注册</span>
                    <div class="c-auth-field">
                        <UiIcon class="c-auth-field__icon">
                            <User />
                        </UiIcon>
                        <input v-model="signupForm.username" class="c-auth-field__input" type="text" placeholder="昵称" required />
                    </div>
                    <div class="c-auth-field">
                        <UiIcon class="c-auth-field__icon">
                            <Message />
                        </UiIcon>
                        <input v-model="signupForm.email" class="c-auth-field__input" type="email" placeholder="邮箱" required />
                    </div>
                    <div class="c-auth-field">
                        <UiIcon class="c-auth-field__icon">
                            <Lock />
                        </UiIcon>
                        <input v-model="signupForm.password" class="c-auth-field__input" type="password" placeholder="密码" required />
                    </div>
                    <div class="c-auth-field c-auth-field--inline">
                        <input v-model="signupForm.captcha" class="c-auth-field__input" type="text" placeholder="验证码" required />
                        <UiButton class="c-auth-code-button" type="primary" link @click="getCode" :disabled="isCounting">
                            {{ isCounting ? `${countdown}s` : '获取验证码' }}
                        </UiButton>
                    </div>
                    <button class="c-auth-submit c-auth-submit--spaced">立即注册</button>
                </form>
            </div>

            <div class="c-auth-layout__form c-auth-layout__form--sign-in" v-if="!isEmailSignIn">
                <form class="c-auth-layout__form-inner" @submit.prevent="handleSignIn">
                    <h1 class="c-auth-layout__title">欢迎回来</h1>
                    <GoogleSignInButton v-if="googleEnabled" @click="handleGoogleLogin" />
                    <p v-if="oauthFailed" class="c-auth-oauth-error" role="alert">
                        Google 登录未完成，请重试或使用邮箱登录。
                    </p>
                    <span class="c-auth-caption">使用邮箱和密码登录</span>
                    <div class="c-auth-field">
                        <UiIcon class="c-auth-field__icon">
                            <Message />
                        </UiIcon>
                        <input v-model="signInForm.email" class="c-auth-field__input" type="email" placeholder="邮箱" required />
                    </div>
                    <div class="c-auth-field">
                        <UiIcon class="c-auth-field__icon">
                            <Lock />
                        </UiIcon>
                        <input v-model="signInForm.password" class="c-auth-field__input" type="password" placeholder="密码" required />
                    </div>
                    <div class="c-auth-actions">
                        <span class="c-auth-action-link" @click.prevent="toggleEmailSignIn(true)">验证码登录</span>
                        <span class="c-auth-action-link">忘记密码？</span>
                    </div>
                    <button class="c-auth-submit c-auth-submit--spaced">登录</button>
                </form>
            </div>

            <div class="c-auth-layout__form c-auth-layout__form--sign-in" v-if="isEmailSignIn">
                <form class="c-auth-layout__form-inner" @submit.prevent="handleEmailSignIn">
                    <h1 class="c-auth-layout__title">验证码登录</h1>
                    <GoogleSignInButton v-if="googleEnabled" @click="handleGoogleLogin" />
                    <p v-if="oauthFailed" class="c-auth-oauth-error" role="alert">
                        Google 登录未完成，请重试或使用邮箱登录。
                    </p>
                    <span class="c-auth-caption">使用邮箱验证码登录</span>
                    <div class="c-auth-field">
                        <UiIcon class="c-auth-field__icon">
                            <Message />
                        </UiIcon>
                        <input v-model="signInForm.email" class="c-auth-field__input" type="email" placeholder="邮箱" required />
                    </div>
                    <div class="c-auth-field c-auth-field--inline">
                        <input v-model="signInForm.captcha" class="c-auth-field__input" type="text" placeholder="验证码" required />
                        <UiButton class="c-auth-code-button" type="primary" link @click="getEmailCode" :disabled="isCounting">
                            {{ isCounting ? `${countdown}s` : '获取验证码' }}
                        </UiButton>
                    </div>
                    <div class="c-auth-actions">
                        <span class="c-auth-action-link" @click.prevent="toggleEmailSignIn(false)">密码登录</span>
                        <span class="c-auth-action-link">忘记密码？</span>
                    </div>
                    <button class="c-auth-submit c-auth-submit--spaced">登录</button>
                </form>
            </div>

            <div class="c-auth-layout__overlay-shell">
                <div class="c-auth-layout__overlay">
                    <div class="c-auth-layout__overlay-panel c-auth-layout__overlay-panel--left">
                        <h1 class="c-auth-layout__overlay-title">已有账号？</h1>
                        <p class="c-auth-layout__overlay-copy">请使用您的账号进行登录，畅享更多功能</p>
                        <button class="c-auth-ghost" @click="togglePanel(false)">去登录</button>
                    </div>
                    <div class="c-auth-layout__overlay-panel c-auth-layout__overlay-panel--right">
                        <h1 class="c-auth-layout__overlay-title">没有账号?</h1>
                        <p class="c-auth-layout__overlay-copy">立即注册加入我们，开启您的创作之旅</p>
                        <button class="c-auth-ghost" @click="togglePanel(true)">去注册</button>
                    </div>
                </div>
            </div>
        </div>
    </main>
</template>

<script setup>
import UiButton from '@/components/ui/UiButton.vue';
import { UiIcon } from '@/components/ui/primitives.js';
import { ref, onMounted } from 'vue';
import { User, Lock, Mail as Message } from '@/components/ui/icons.js';
import { notify } from '@/utils/feedback.js';
import { setTokens } from '@/utils/token.js';
import { useRoute, useRouter } from 'vue-router';
import { rememberOAuthReturn, resolveLoginReturn, takeOAuthReturn } from '@/router/login-return.js';
import { useLoginLogic } from "./Login/_hooks/useLoginLogic.js";
import { getOAuthProviders, oauthLogin } from "@/views/user/_domain/user.js";
import GoogleSignInButton from './components/GoogleSignInButton.vue';

const route = useRoute();
const router = useRouter();
const isSignUpPanelActive = ref(false);
const googleEnabled = ref(false);
const oauthFailed = ref(false);

async function completeLogin(tokens, message = '登录成功', next = route.query.next) {
    setTokens(tokens);
    notify.success(message);
    await router.replace(resolveLoginReturn(router, next));
}

const {
  signupForm,
  signInForm,
  countdown,
  isCounting,
  isEmailSignIn,
  handleSignUp,
  handleSignIn,
  handleEmailSignIn,
  getCode,
  getEmailCode,
  toggleEmailSignIn
} = useLoginLogic(completeLogin);

function togglePanel(isSignUp) {
    isSignUpPanelActive.value = isSignUp;
}

function handleGoogleLogin() {
    rememberOAuthReturn(resolveLoginReturn(router, route.query.next));
    oauthLogin('google');
}

onMounted(async () => {
    const { accessToken, refreshToken, error, next } = route.query;
    const oauthReturn = takeOAuthReturn();
    if (accessToken || refreshToken || error) {
        const destination = oauthReturn ?? next;
        if (!error && typeof accessToken === 'string' && accessToken.trim()
            && typeof refreshToken === 'string' && refreshToken.trim()) {
            await completeLogin({ accessToken, refreshToken }, '登录成功', destination);
            return;
        }

        const retryDestination = resolveLoginReturn(router, destination);
        await router.replace({
            name: 'Login',
            query: retryDestination === '/' ? {} : { next: retryDestination }
        });
        oauthFailed.value = true;
    }

    const providers = await getOAuthProviders().catch(() => []);
    googleEnabled.value = providers.includes('google');
});
</script>
