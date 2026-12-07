const TOKEN_KEY = 'cinematic_bgm_token';

export function getToken() {
    return localStorage.getItem(TOKEN_KEY);
}

export function setToken(token) {
    if (token) {
        localStorage.setItem(TOKEN_KEY, token);
    } else {
        localStorage.removeItem(TOKEN_KEY);
    }
}

async function request(path, options = {}) {
    const headers = new Headers(options.headers || {});
    if (options.body && !(options.body instanceof FormData)) {
        headers.set('Content-Type', 'application/json');
    }
    const token = getToken();
    if (token) {
        headers.set('Authorization', `Bearer ${token}`);
    }

    const res = await fetch(path, { ...options, headers });
    const contentType = res.headers.get('Content-Type') || '';

    if (!res.ok) {
        let message = `Request failed (${res.status})`;
        if (contentType.includes('application/json')) {
            try {
                const err = await res.json();
                message = err.message || err.error || message;
            } catch (_) {
                // ignore JSON parse failure
            }
        }
        const error = new Error(message);
        error.status = res.status;
        throw error;
    }

    if (contentType.includes('application/json')) {
        return res.json();
    }
    return res;
}

export const api = {
    getMetadata() {
        return request('/api/engine/metadata');
    },
    getDirectorStatus() {
        return request('/api/director/status');
    },
    planScene(payload) {
        return request('/api/director/plan', {
            method: 'POST',
            body: JSON.stringify(payload)
        });
    },
    register(payload) {
        return request('/api/auth/register', {
            method: 'POST',
            body: JSON.stringify(payload)
        });
    },
    login(payload) {
        return request('/api/auth/login', {
            method: 'POST',
            body: JSON.stringify(payload)
        });
    },
    me() {
        return request('/api/auth/me');
    },
    generate(payload) {
        return request('/api/compositions/generate', {
            method: 'POST',
            body: JSON.stringify(payload)
        });
    },
    async generateStream(payload, onProgress) {
        const headers = new Headers({ 'Content-Type': 'application/json' });
        const token = getToken();
        if (token) {
            headers.set('Authorization', `Bearer ${token}`);
        }

        const res = await fetch('/api/compositions/generate/stream', {
            method: 'POST',
            headers,
            body: JSON.stringify(payload)
        });

        const contentType = res.headers.get('Content-Type') || '';
        if (!res.ok) {
            let message = `Request failed (${res.status})`;
            if (contentType.includes('application/json')) {
                try {
                    const err = await res.json();
                    message = err.message || err.error || message;
                } catch (_) {
                    // ignore JSON parse failure
                }
            }
            const error = new Error(message);
            error.status = res.status;
            throw error;
        }

        if (!res.body || typeof res.body.getReader !== 'function') {
            return this.generate(payload);
        }

        const reader = res.body.getReader();
        const decoder = new TextDecoder();
        let buffer = '';
        let finalResult = null;

        while (true) {
            const { value, done } = await reader.read();
            if (done) break;
            buffer += decoder.decode(value, { stream: true });

            let newlineIdx;
            while ((newlineIdx = buffer.indexOf('\n')) !== -1) {
                const line = buffer.slice(0, newlineIdx).trim();
                buffer = buffer.slice(newlineIdx + 1);
                if (!line) continue;
                const evt = JSON.parse(line);
                if (evt.type === 'progress' && typeof onProgress === 'function') {
                    onProgress(evt);
                } else if (evt.type === 'complete') {
                    finalResult = evt.result;
                }
            }
        }

        const trailing = buffer.trim();
        if (trailing) {
            const evt = JSON.parse(trailing);
            if (evt.type === 'complete') {
                finalResult = evt.result;
            }
        }

        if (!finalResult) {
            throw new Error('Generation stream ended without a completion payload.');
        }
        return finalResult;
    },
    getHistory(filter = 'ALL') {
        const q = filter && filter !== 'ALL' ? `?filter=${encodeURIComponent(filter)}` : '';
        return request(`/api/compositions${q}`);
    },
    getComposition(id) {
        return request(`/api/compositions/${id}`);
    },
    toggleFavourite(id, value) {
        return request(`/api/compositions/${id}/favourite`, {
            method: 'PATCH',
            body: JSON.stringify(value === undefined ? {} : { value })
        });
    },
    selectComposition(id, value) {
        return request(`/api/compositions/${id}/select`, {
            method: 'PATCH',
            body: JSON.stringify(value === undefined ? {} : { value })
        });
    },
    compareCompositions(ids) {
        return request(`/api/compositions/compare?ids=${ids.join(',')}`);
    },
    refineComposition(id, payload) {
        return request(`/api/compositions/${id}/refine`, {
            method: 'POST',
            body: JSON.stringify(payload || {})
        });
    },
    deleteComposition(id) {
        return request(`/api/compositions/${id}`, { method: 'DELETE' });
    },
    getAudioStatus() {
        return request('/api/audio/status');
    },
    getAudioCatalog() {
        return request('/api/audio/catalog');
    },
    startAudioJob(compositionId, payload) {
        return request(`/api/compositions/${compositionId}/audio/jobs`, {
            method: 'POST',
            body: JSON.stringify(payload || {})
        });
    },
    getAudioJob(jobId) {
        return request(`/api/audio/jobs/${jobId}`);
    },
    async fetchBlob(url, fallbackFilename) {
        const res = await request(url);
        const blob = await res.blob();
        const disposition = res.headers.get('Content-Disposition') || '';
        const match = disposition.match(/filename="?([^"]+)"?/i);
        const filename = match ? match[1] : fallbackFilename;
        return { blob, filename };
    },
    async downloadFile(url, fallbackFilename) {
        const { blob, filename } = await this.fetchBlob(url, fallbackFilename);

        const objectUrl = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = objectUrl;
        a.download = filename;
        document.body.appendChild(a);
        a.click();
        a.remove();
        URL.revokeObjectURL(objectUrl);
    }
};
