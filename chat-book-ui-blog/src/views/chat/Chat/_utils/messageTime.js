const clockFormat = new Intl.DateTimeFormat('zh-CN', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });
const shortDateFormat = new Intl.DateTimeFormat('zh-CN', { month: 'numeric', day: 'numeric' });
const fullDateFormat = new Intl.DateTimeFormat('zh-CN', { year: 'numeric', month: 'long', day: 'numeric' });

export function parseMessageTime(value) {
    if (!(value instanceof Date) && typeof value !== 'string') return null;
    const date = value instanceof Date ? value : new Date(value.replace(' ', 'T'));
    return Number.isNaN(date.getTime()) ? null : date;
}

export function isSameMessageDay(first, second) {
    return first && second && first.toDateString() === second.toDateString();
}

function relativeDay(date) {
    const today = new Date();
    if (isSameMessageDay(date, today)) return '今天';
    today.setDate(today.getDate() - 1);
    if (isSameMessageDay(date, today)) return '昨天';
    return '';
}

export function formatMessageDay(date) {
    return relativeDay(date) || fullDateFormat.format(date);
}

export function formatMessageClock(date) {
    return clockFormat.format(date);
}

export function formatConversationTime(date) {
    const day = relativeDay(date);
    if (day === '今天') return formatMessageClock(date);
    return day || shortDateFormat.format(date);
}
