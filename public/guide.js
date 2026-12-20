(() => {
    // Pace tour commands against the shared two-per-second admission limit.
    let last = 0;
    async function request(command, signal, status) {
        await new Promise(resolve => setTimeout(resolve, Math.max(0, last + 600 - Date.now())));
        signal.throwIfAborted();
        status(command + ' · The first request may take up to two minutes.');
        const result = await send(command, signal);
        last = Date.now();
        signal.throwIfAborted();
        if (!result) throw Error(statusLine.textContent + ' Restart for a fresh session if needed.');
        return result;
    }

    function verify(ok) {
        if (!ok) throw Error('The result differs from the example. Restart to try with fresh data.');
    }
    async function execute(command, expected, signal, status) {
        input.value = command;
        const [,reply,...rows] = (await request(command, signal, status)).split('\n');
        verify(reply === expected);
        return new Map(rows.map(row => {
            const [key,value,,slot] = row.split(' ');
            return [key, {value, shard:Number(slot) % 4}];
        }));
    }
    const wait = ms => new Promise(resolve => setTimeout(resolve, ms));
    const initial = ['#keys','#slots','#log','#count'].map(selector => {
        const node = $(selector), snapshot = node.cloneNode(true);
        return () => node.replaceChildren(...snapshot.cloneNode(true).childNodes);
    });
    function reset() {
        token = '-';
        commands.length = cursor = 0;
        draft = '';
        initial.forEach(restore => restore());
        statusLine.removeAttribute('data-error');
        statusLine.textContent = 'Tour · Fresh session';
        input.value = 'SET visits 41';
        $('#loop-model')?.remove();
    }
    function commandStep(action, expected, summary) {
        return {target:'form', action, resultTarget:'#log', prepare:() => input.value = action,
            async run(signal, status) {
                await execute(action, expected, signal, status);
                return summary;
            }};
    }

    // Illustrate readiness scheduling independently of the serialized HTTP demo.
    function model() {
        if ($('#loop-model')) return;
        const panel = document.createElement('div');
        panel.id = 'loop-model';
        panel.innerHTML = '<h3>Event loop · illustrative model</h3><div class="flow"><span>A · idle</span><span>B · ready</span><span>C · ready</span></div>';
        $('#architecture .path').after(panel);
    }
    async function schedule(signal, status) {
        const clients = document.querySelectorAll('#loop-model span');
        // Real lookups feed an illustrative queue. The HTTP gate serializes them.
        for (const [i, key, expected] of [[1, 'visits', '42'], [2, 'orders', '7']]) {
            const label = 'ABC'[i];
            clients[i].className = 'serving';
            clients[i].textContent = label + ' · GET ' + key;
            const rows = await execute('GET ' + key, expected, signal, status);
            verify(rows.get(key)?.value === expected);
            clients[i].className = 'served';
            clients[i].textContent = label + ' · ' + key + ' = ' + rows.get(key).value;
        }
        return 'Gratis returned both values. The diagram shows how a worker can handle ready requests without waiting for idle A. The demo sends these reads one at a time.';
    }

    window.guide = {reset, steps:[
        {title:'Why does a page feel slow?', target:'#log',
         text:'Imagine reading a visit count from slow storage on every page load. Those waits add up. Gratis keeps frequently used values in fast working memory. Next starts a fresh session.',
         detail:'This tour starts a fresh session. Memory is limited and data can disappear on restart. Keep important records in durable storage.'},
        {title:'Save a visit count', text:'SET puts a value under a name. Our name (the key) is visits. Its starting value is 41.',
         detail:'The hosted Java server stores demo keys in memory for up to ten minutes.',
         ...commandStep('SET visits 41','+OK','Gratis accepted 41 under visits. You can now look it up by name.')},
        {title:'Read it back', text:'GET asks for the current value of a key. Try it with visits.',
         detail:'The round trip includes the network, the demo gateway and its inspection commands.',
         ...commandStep('GET visits','41','The server returned 41. Reading the count left it unchanged.')},
        {title:'Count one more visitor', text:'Two people could both read 41 and both write 42, losing a visit. INCR lets the server add one in a single step.',
         detail:'Each increment runs atomically on the owning worker. Here we issue one increment, so this is not a concurrency test.',
         ...commandStep('INCR visits',':42','The counter went from 41 to 42. A second increment would start from 42.')},
        {title:'Share the work', target:'#slots', resultTarget:'#slots',
         text:'A shard owns part of the data. Add orders and see where both keys would land with four independent shards. This demo runs one.',
         detail:'The server calculates a slot from each session-prefixed key. The bars project the slot number modulo four. Cross-shard work can require coordination.',
         action:'SET orders 7', async run(signal,status) {
            const rows = await execute('SET orders 7','+OK',signal,status);
            verify(rows.get('orders')?.value === '7' && rows.get('visits')?.value === '42');
            return 'visits → S' + rows.get('visits').shard + ' and orders → S' + rows.get('orders').shard +
                '. Each worker could handle its own key independently.';
         }},
        {title:'Skip the waiting', target:'#loop-model', prepare:model,
         text:'Run two real reads. The diagram illustrates how a worker could serve B and C while connection A is quiet.',
         detail:'Java NIO signals ready connections. The event loop processes available commands and buffers replies without blocking on idle connections. The public HTTP gate runs requests serially.',
         action:'Read visits and orders', run:schedule},
        {title:'Let a key disappear', target:'#keys', resultTarget:'#log',
         text:'Create a temporary ticket. EXPIRE gives it three seconds. TTL checks how much time is left.',
         detail:'TTL returns seconds remaining, then −2 when the key is missing. We ask the server again after the countdown.',
         action:'Set ticket and check TTL', async run(signal,status) {
            await execute('SET ticket valid','+OK',signal,status);
            await execute('EXPIRE ticket 3',':1',signal,status);
            const [,ttl] = (await request('TTL ticket',signal,status)).split('\n');
            verify(/^:[0-3]$/.test(ttl));
            for (let i = Number(ttl.slice(1)); i >= 0; i--) {
                status('TTL returned ' + ttl.slice(1) + 's · ' + (i ? i + 's left to wait' : 'Checking expiry…'));
                await wait(i ? 1000 : 650);
                signal.throwIfAborted();
            }
            await execute('TTL ticket',':-2',signal,status);
            return 'The server reported ' + ttl.slice(1) + ' seconds, then −2. The ticket disappeared without a delete command.';
         }},
        {title:'One payment, three servers', target:'#claims',
         text:'MeshLedger can use Gratis as a shared register. When copies arrive, only the first server to reserve a payment’s fingerprint gets to process it.',
         detail:'In the separate integration test, three replicas used SET NX (set only if absent) to share claims alongside a PostgreSQL ledger. All 1,000 extra deliveries were identified. This temporary demo store is separate from that system.'},
        {title:'How fast was it?', target:'#results .barchart', prepare:() => showBenchmark(1),
         text:'With 64 connections sending one request at a time, Gratis handled about 133,000 operations per second versus Redis’s 120,000. Redis had slightly shorter waits at the slow end.',
         detail:'Medians of five 20-second runs after warmup, ten reads per write. Sending 16 requests ahead raised throughput for both. Four Gratis shards increased throughput but worsened the 99th percentile latency. These numbers apply to this benchmark.'}
    ]};
})();
