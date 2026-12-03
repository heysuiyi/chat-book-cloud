import { ref, reactive } from 'vue';
import { notify } from '@/utils/feedback.js';
import { captcha, login, signUp, loginByEmailCode } from "@/views/user/_domain/user.js";
import { setTokens } from "@/utils/token.js";

export function useLoginLogic() {
  const signupForm = reactive({
    username: '',
    email: '',
    password: '',
    captcha: ''
  });

  const signInForm = reactive({
    email: '',
    password: '',
    captcha: ''
  });

  const countdown = ref(0);
  const isCounting = ref(false);
  const isEmailSignIn = ref(false);

  const startCountdown = (time) => {
    countdown.value = time;
    isCounting.value = true;
    const interval = setInterval(() => {
      if (countdown.value > 0) {
        countdown.value--;
      } else {
        clearInterval(interval);
        isCounting.value = false;
      }
    }, 1000);
  };

  const handleSignUp = async () => {
    if (!signupForm.captcha) {
      notify.warning('请填写验证码');
      return;
    }
    try {
      const data = await signUp(signupForm);
      setTokens(data);
      notify.success('注册成功');
      window.location.href = '/';
      return true;
    } catch (e) {
      console.error(e);
    }
    return false;
  };

  const handleSignIn = async () => {
    try {
      const data = await login(signInForm);
      setTokens(data);
      notify.success('登录成功');
      window.location.href = '/';
      return true;
    } catch (e) {
      console.error(e);
    }
    return false;
  };

  const handleEmailSignIn = async () => {
    if (!signInForm.captcha) {
      notify.warning('请填写验证码');
      return;
    }
    try {
      const data = await loginByEmailCode({
        email: signInForm.email,
        captcha: signInForm.captcha
      });
      setTokens(data);
      notify.success('登录成功');
      window.location.href = '/';
      return true;
    } catch (e) {
      console.error(e);
    }
    return false;
  };

  const getCode = async () => {
    if (signupForm.email === '') {
      notify.warning('请填写邮箱');
      return;
    }
    try {
      const params = await captcha(signupForm.email);
      if (params) {
        notify.success('验证码发送成功');
      }
      startCountdown(120);
    } catch (e) {
      console.error(e);
    }
  };

  const getEmailCode = async () => {
    if (signInForm.email === '') {
      notify.warning('请填写邮箱');
      return;
    }
    try {
      const params = await captcha(signInForm.email);
      if (params) {
        notify.success('验证码发送成功');
      }
      startCountdown(120);
    } catch (e) {
      console.error(e);
    }
  };

  const toggleEmailSignIn = (isEmail) => {
    isEmailSignIn.value = isEmail;
  };

  return {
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
  };
}
