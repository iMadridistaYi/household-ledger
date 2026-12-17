(() => {
    const release = document.getElementById('releaseDialog');
    document.getElementById('versionButton')?.addEventListener('click', () => release.showModal());
    release?.addEventListener('click', event => {
        if (event.target === release) release.close();
    });
    function drawCharts() {
        const night = document.documentElement.dataset.skin === 'night';
        const palette = night ? ['#5fe2fc','#b49aff','#45d7ae','#ffc474','#ff90b7','#93a9d8']
            : ['#4265eb','#108c9e','#9472dc','#dc864d','#507599','#bf6083'];
        if (window.Chart) {
            const style = getComputedStyle(document.documentElement);
            Chart.defaults.color = style.getPropertyValue('--muted').trim();
            Chart.defaults.borderColor = style.getPropertyValue('--line').trim();
        }
        const money = new Intl.NumberFormat('zh-CN', {style: 'currency', currency: 'CNY'});

        for (const chart of document.querySelectorAll('[data-chart]')) {
            const canvas = chart.querySelector('canvas');
            window.Chart?.getChart(canvas)?.destroy();
            const labels = new Map();
            const series = new Map();
            const doughnut = chart.dataset.chart === 'doughnut';
            for (const point of chart.querySelectorAll('[data-label]')) {
                const label = point.dataset.label;
                const key = point.dataset.series;
                const value = point.dataset.value;
                // Each doughnut slice is a distinct account, even when names match.
                const identity = doughnut ? labels.size : (point.dataset.pointId ?? label);
                labels.set(identity, label);
                if (!key || value == null || value === '' || !Number.isFinite(Number(value))) continue;
                if (!series.has(key)) series.set(key, {name: point.dataset.seriesLabel || key, values: new Map()});
                series.get(key).values.set(identity, Number(value));
            }
            if (!window.Chart || !series.size) {
                canvas.hidden = true;
                continue;
            }
            const categories = Array.from(labels.keys());
            const horizontal = chart.dataset.chart === 'horizontal';
            const currentType = horizontal ? 'bar' : chart.dataset.chart;
            const datasets = Array.from(series.values(), (item, index) => {
                const color = palette[index % palette.length];
                return {
                    label: item.name,
                    data: categories.map(category => item.values.get(category) ?? null),
                    backgroundColor: doughnut ? categories.map((_, i) => palette[i % palette.length]) : color,
                    borderColor: doughnut ? 'transparent' : color,
                    borderWidth: doughnut ? 2 : 2.5,
                    borderRadius: currentType === 'bar' ? 5 : 0,
                    pointRadius: 3,
                    tension: .22,
                    spanGaps: false
                };
            });
            new Chart(canvas, {
                type: currentType,
                data: {labels: Array.from(labels.values()), datasets},
                options: {
                    responsive: true,
                    maintainAspectRatio: false,
                    indexAxis: horizontal ? 'y' : 'x',
                    plugins: {
                        legend: {display: !doughnut && datasets.length > 1, position: 'bottom'},
                        tooltip: {callbacks: {label: context => money.format(Number(context.raw))}}
                    },
                    scales: doughnut ? {} : {
                        x: {ticks: {maxRotation: 0, autoSkip: true}, grid: {display: horizontal}},
                        y: {grid: {display: !horizontal}}
                    }
                }
            });
        }

    }
    drawCharts();
    window.addEventListener('ledger-theme', drawCharts);

    function accountFields(form) {
        const kind = form.elements.kind;
        const loan = kind.value === 'LOAN';
        const isNew = !form.elements.id;
        form.querySelector('[data-creditor-label]').textContent = loan ? '欠款对象' : '债权人';
        if (form.elements.loanOpening) {
            form.elements.loanOpening.required = loan && isNew;
            form.elements.loanOpenedOn.required = loan && isNew;
        }
        form.elements.counterparty.required = loan && isNew;
        const details = form.querySelector('[data-loan-terms]');
        for (const name of ['annualInterestPercent','nextPaymentDate']) {
            const label = form.elements[name].closest('label');
            if (loan) details.querySelector('.fields').append(label);
            else details.before(label);
        }
        const fields = form.querySelectorAll('[data-kinds]');
        for (const field of fields) {
            field.hidden = !field.dataset.kinds.split(' ').includes(kind.value);
            const control = field.querySelector('input,select');
            if (control && (field.tagName === 'LABEL' || control.name === 'cashRule')) control.disabled = field.hidden;
        }
    }
    document.querySelectorAll('.account-form').forEach(accountFields);
    document.addEventListener('change', event => {
        if (event.target.matches('.account-form [name=kind]')) accountFields(event.target.form);
    });
    document.addEventListener('ledger-account-fields', () => document.querySelectorAll('.account-form').forEach(accountFields));
})();
