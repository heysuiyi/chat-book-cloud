import request from './http.js';

export function upload(url, file) {
    const body = new FormData();
    body.append('file', file);
    return request.post(url, body);
}
