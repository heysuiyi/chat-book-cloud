// 心跳只能说明连接可用。聊天和首稿分别确认请求是否仍被处理。
const START_WAIT = 12_000;
const PROGRESS_WAIT = 45_000;
const STOP_WAIT = 8_000;
const RECONNECT_WAIT = 20_000;
const CHECK_WAIT = 8_000;
const HISTORY_WAIT = 10_000;
// 模型默认超时 300 秒，预留排队及保存时间。只有业务进度才重置这段时间。
const MAX_SILENCE = 330_000;

export function watchAgentRun({ probe, readHistory, reconcile, setNotice, releaseStop }) {
    let timer;
    let phase;
    let revision = 0;
    let lastProgress = Date.now();
    let stopSent = false;
    let pendingStop;

    function resolveStopCheck(running) {
        pendingStop?.(running);
        pendingStop = null;
    }

    function wait(next, delay, action) {
        clearTimeout(timer);
        revision++;
        phase = next;
        if (next !== 'checking') resolveStopCheck(next === 'streaming');
        timer = setTimeout(action, delay);
    }

    function sync() {
        setNotice('正在同步已保存的结果…');
        const finish = detail => {
            if (phase !== 'sync' || revision !== attempt) return;
            dispose();
            reconcile(detail);
        };
        wait('sync', HISTORY_WAIT, () => finish(null));
        const attempt = revision;
        Promise.resolve().then(readHistory).then(finish, () => finish(null));
    }

    function offline() {
        // 反复握手失败不能无限推迟恢复。
        if (phase === 'offline' || phase === 'sync' || phase === 'done') return;
        setNotice('连接已断开，正在重连…');
        wait('offline', RECONNECT_WAIT, sync);
    }

    function check() {
        if (Date.now() - lastProgress >= MAX_SILENCE) return sync();
        setNotice('正在确认生成进度…');
        wait('checking', CHECK_WAIT, sync);
        if (!probe()) offline();
    }

    function streaming() {
        if (stopSent) {
            stopSent = false;
            releaseStop();
        }
        setNotice('');
        const remaining = MAX_SILENCE - (Date.now() - lastProgress);
        wait('streaming', Math.min(remaining, PROGRESS_WAIT), check);
    }

    function dispose() {
        clearTimeout(timer);
        phase = 'done';
        resolveStopCheck(false);
        setNotice('');
    }

    wait('starting', START_WAIT, check);
    return {
        progress() {
            if (phase === 'done') return;
            lastProgress = Date.now();
            if (phase !== 'stopping') streaming();
        },
        // 重连后先确认任务还在运行，避免迟到的停止确认盖掉离线期间保存的结果。
        canStop() {
            if (phase === 'checking') return new Promise(resolve => { pendingStop = resolve; });
            return phase === 'starting' || phase === 'streaming';
        },
        stopping() {
            if (phase === 'done') return;
            stopSent = true;
            wait('stopping', STOP_WAIT, check);
        },
        stopFailed() {
            stopSent = false;
            if (phase !== 'done') streaming();
        },
        offline,
        connected() {
            if (phase === 'offline') check();
        },
        state(active) {
            if (phase !== 'checking') return;
            if (!active) return sync();
            streaming();
        },
        dispose
    };
}
