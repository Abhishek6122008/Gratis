// Recorded medians from bench/day30.md. These are independent of the live session.
const measured = {
    1: [132902, 119897, 'Redis had slightly lower p99 latency at depth 1 (1.023 vs 1.047 ms).'],
    16: [1013811, 729549, 'At depth 16, four Gratis shards reached 1,153,630 ops/s but raised p99 from 2.039 to 2.527 ms.']
};
function showBenchmark(depth) {
    const [gratis, redis, trade] = measured[depth];
    $('#gval').textContent = gratis.toLocaleString('en-US');
    $('#rval').textContent = redis.toLocaleString('en-US');
    $('#gbar').style.width = '100%';
    $('#rbar').style.width = (100 * redis / gratis) + '%';
    $('#delta').textContent = '+' + ((gratis / redis - 1) * 100).toFixed(1) + '%';
    $('#trade').textContent = trade;
    document.querySelectorAll('[data-depth]').forEach(tab => {
        const selected = Number(tab.dataset.depth) === depth;
        tab.setAttribute('aria-pressed', String(selected));
        tab.classList.toggle('active', selected);
    });
}
document.querySelectorAll('[data-depth]').forEach(tab => {
    tab.onclick = () => showBenchmark(Number(tab.dataset.depth));
});
showBenchmark(1);
