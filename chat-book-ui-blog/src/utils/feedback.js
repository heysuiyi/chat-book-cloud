import { shallowReactive } from 'vue';

export const messages = shallowReactive([]);
export const confirmations = shallowReactive([]);
let nextId = 0;

export function dismissMessage(id) {
    const index = messages.findIndex(message => message.id === id);
    if (index === -1) return;
    const [message] = messages.splice(index, 1);
    clearTimeout(message.timer);
    message.onClose?.();
}

export function notify(input) {
    const options = typeof input === 'string' ? { message: input } : input;
    const entry = { id: ++nextId, type: 'info', duration: 3000, ...options };
    if (entry.duration > 0) entry.timer = setTimeout(() => dismissMessage(entry.id), entry.duration);
    messages.push(entry);
    return { close: () => dismissMessage(entry.id) };
}

for (const type of ['success', 'warning', 'error', 'info']) {
    notify[type] = input => notify(typeof input === 'string' ? { message: input, type } : { ...input, type });
}

export function confirmAction(message, title, options = {}) {
    return new Promise((resolve, reject) => {
        confirmations.push({ id: ++nextId, message, title, ...options, resolve, reject });
    });
}

export function settleConfirmation(action, entry = confirmations[0]) {
    if (!entry || entry !== confirmations[0]) return;
    const finish = () => {
        if (entry !== confirmations[0]) return;
        confirmations.shift();
        if (action === 'confirm') entry.resolve(action);
        else entry.reject(action === 'close' && !entry.distinguishCancelAndClose ? 'cancel' : action);
    };
    if (entry.beforeClose) entry.beforeClose(action, entry, finish);
    else finish();
}
