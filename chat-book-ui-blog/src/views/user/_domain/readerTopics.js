import request from '@/utils/http.js';

const readerTopicsPath = '/article/reader-topics';

export function getReaderTopicOptions() {
    return request.get(`${readerTopicsPath}/catalog`);
}

export function setReaderTopicFollowed(topicId, followed) {
    const path = `${readerTopicsPath}/${topicId}`;
    return followed ? request.put(path) : request.delete(path);
}
