const button = document.querySelector('#preview');
const output = document.querySelector('#previewResult');
button.onclick = async () => {
    button.disabled = true;
    output.textContent = 'Waking the backend… A cold start can take a minute or two.';
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 120000);
    try {
        for (let attempt = 0; attempt < 10; attempt++) {
            try {
                const response = await fetch(api + '/demo', {signal: controller.signal, credentials: 'omit'});
                if (response.ok) {
                    const data = await response.json();
                    if (typeof data.result === 'string') {
                        output.textContent = data.result;
                        return;
                    }
                }
                if (response.status === 403 || response.status === 429) break;
            } catch {
                // A sleeping proxy may return HTML or omit CORS headers.
            }
            if (controller.signal.aborted || attempt === 9) break;
            await new Promise(resolve => setTimeout(resolve, 10000));
        }
        output.textContent = 'The demo is busy or unavailable. Try again in a moment.';
    } finally {
        clearTimeout(timeout);
        button.disabled = false;
    }
};
