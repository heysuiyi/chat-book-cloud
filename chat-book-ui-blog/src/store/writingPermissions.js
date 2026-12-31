import { ref } from 'vue';
import { sessionRevision } from '@/utils/token.js';
import { notify } from '@/utils/feedback.js';
import { getWritingPermissions, setWritingPermissions } from '@/views/creator/_domain/agent.js';

// 选项由账号保存。每次发送固定本次看到的值，服务端会拒绝过期选择。
export function useWritingPermissions() {
    const approvalMode = ref('manual');
    const permissionsBusy = ref(false);
    const permissionsError = ref(false);
    let account = sessionRevision();

    async function sync(mode) {
        const revision = sessionRevision();
        if (account !== revision) {
            account = revision;
            approvalMode.value = 'manual';
            permissionsError.value = true;
            // 旧账号弹出的确认框不能为新账号授权。
            mode = undefined;
        } else if (permissionsBusy.value) return;
        permissionsBusy.value = true;
        try {
            const result = mode ? await setWritingPermissions(mode) : await getWritingPermissions();
            if (revision !== sessionRevision()) return;
            if (!['manual', 'full-access'].includes(result?.approvalMode) || (mode && result.approvalMode !== mode)) {
                throw new Error('未取得有效的写作权限');
            }
            approvalMode.value = result.approvalMode;
            permissionsError.value = false;
        } catch {
            if (revision !== sessionRevision()) return;
            permissionsError.value = true;
            if (mode) notify.error('权限切换未确认，请重新选择');
        } finally {
            if (revision === account) {
                permissionsBusy.value = false;
                if (revision !== sessionRevision()) void sync();
            }
        }
    }

    function selection() {
        if (account !== sessionRevision() || permissionsError.value || permissionsBusy.value) {
            notify.warning('请等写作权限同步后再发送');
            if (account !== sessionRevision() || !permissionsBusy.value) void sync();
            return null;
        }
        return approvalMode.value;
    }

    return {
        approvalMode, permissionsBusy, permissionsError, selection,
        loadPermissions: () => sync(), selectPermission: mode => sync(mode)
    };
}
