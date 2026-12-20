(() => {
    const {steps, reset} = window.guide;
    const byId = name => document.getElementById('tour-' + name);
    const dialog = document.getElementById('tour');
    const card = dialog.querySelector('.tour-card');
    const details = dialog.querySelector('details');
    const start = byId('start'), action = byId('action'), next = byId('next');
    const back = byId('back'), restart = byId('restart'), status = byId('status');
    const reports = new Map();
    let index, operation, target;

    // Position the spotlight in viewport coordinates so it also tracks manual scrolling.
    function position(center = false) {
        if (!dialog.open) return;
        const width = document.documentElement.clientWidth;
        const height = innerHeight;
        const box = target.getBoundingClientRect();
        const w = dialog.offsetWidth, h = dialog.offsetHeight;
        const dock = matchMedia('(max-width:900px), (max-height:540px)').matches ||
            Math.max(width - box.right, box.left) < w + 38;
        const space = dock ? height - h - 34 : height;
        if (center) {
            const offset = Math.max(16, (space - box.height) / 2);
            window.scrollBy(0, box.top - offset);
            return position();
        }
        const px = n => Math.round(n) + 'px';
        Object.assign(byId('ring').style, {
            top:px(box.top - 5), left:px(box.left - 5),
            height:px(box.height + 10), width:px(box.width + 10)
        });
        dialog.style.left = px(dock ? (width - w) / 2 :
            box.left > width - box.right ? box.left - w - 24 : box.right + 24);
        dialog.style.top = px(dock ? height - h - 12 :
            Math.max(12, Math.min(height - h - 12, box.top + (box.height - h) / 2)));
    }

    function highlight() {
        const step = steps[index];
        const selector = reports.has(index) && step.resultTarget || step.target;
        target = document.querySelector(selector) || document.querySelector('#lab');
        position(true);
    }

    function update() {
        const done = reports.has(index);
        action.hidden = !steps[index].run || done;
        action.disabled = restart.disabled = Boolean(operation);
        back.disabled = !index || Boolean(operation);
        next.disabled = !action.hidden;
        byId('report').hidden = !done;
        byId('answer').textContent = reports.get(index) || '';
        highlight();
    }

    function show(i) {
        index = i;
        const step = steps[i];
        step.prepare?.();
        status.textContent = '';
        byId('count').textContent = 'STEP ' + (i + 1) + ' / ' + steps.length;
        byId('track').replaceChildren(...steps.map((_, n) => {
            const dot = document.createElement('span');
            dot.className = n < i ? 'done' : n === i ? 'current' : '';
            return dot;
        }));
        byId('title').textContent = step.title;
        byId('text').textContent = step.text;
        details.open = false;
        details.hidden = !step.detail;
        byId('detail').textContent = step.detail || '';
        action.textContent = step.action || '';
        next.textContent = i === steps.length - 1 ? 'Finish' : 'Next';
        if (!dialog.open) dialog.showModal();
        update();
        card.scrollTop = 0;
        byId('title').focus({preventScroll:true});
    }

    action.onclick = async () => {
        const step = steps[index];
        const {signal} = operation = new AbortController();
        const setStatus = message => {
            if (!signal.aborted) status.textContent = message;
        };
        action.textContent = 'Working…';
        setStatus('Waiting for the demo server…');
        update();
        try {
            const report = await step.run(signal, setStatus);
            if (signal.aborted) return;
            reports.set(index, report);
            setStatus('');
        } catch (error) {
            setStatus(error.message || 'Could not complete this step. Please try again.');
        } finally {
            if (!signal.aborted) {
                operation = null;
                action.textContent = step.action;
                update();
                (action.hidden ? next : action).focus({preventScroll:true});
                card.scrollTop = card.scrollHeight;
            }
        }
    };

    function close() {
        operation?.abort();
        operation = null;
        dialog.close();
        start.focus();
        start.scrollIntoView({block:'center'});
    }
    start.onclick = restart.onclick = () => {
        if (busy) {
            document.querySelector('#status').scrollIntoView({block:'center'});
            return;
        }
        reports.clear();
        show(0);
    };
    back.onclick = () => show(index - 1);
    next.onclick = () => {
        if (index === 0 && !reports.size) reset?.();
        if (index + 1 === steps.length) close();
        else show(index + 1);
    };
    byId('skip').onclick = close;
    dialog.oncancel = event => { event.preventDefault(); close(); };
    window.addEventListener('resize', () => position(true));
    window.addEventListener('scroll', () => position(), {passive:true});
    new ResizeObserver(() => position(true)).observe(card);
    start.hidden = false;
})();
