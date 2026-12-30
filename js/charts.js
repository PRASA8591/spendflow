/**
 * PrasaTek SpendFlow — Lazy Chart.js Wrapper
 * Loads Chart.js only when charts are actually rendered so initial load stays fast.
 */

import { CHART_COLORS } from './config.js';
import { formatCompact } from './utils.js';

let chartJsPromise = null;
const instances = new Map();

export async function ensureChartJs() {
  if (window.Chart) return window.Chart;
  if (chartJsPromise) return chartJsPromise;
  chartJsPromise = new Promise((resolve, reject) => {
    const script = document.createElement('script');
    script.src = 'https://cdn.jsdelivr.net/npm/chart.js@4.4.7/dist/chart.umd.min.js';
    script.crossOrigin = 'anonymous';
    script.async = true;
    script.onload = () => resolve(window.Chart);
    script.onerror = () => {
      chartJsPromise = null;
      reject(new Error('Chart library could not load offline.'));
    };
    document.head.appendChild(script);
  });
  return chartJsPromise;
}

export function destroyChart(key) {
  const existing = instances.get(key);
  if (existing) {
    existing.destroy();
    instances.delete(key);
  }
}

export function destroyAllCharts() {
  for (const ch of instances.values()) {
    try { ch.destroy(); } catch {}
  }
  instances.clear();
}

function getThemeColors() {
  const isDark = document.documentElement.getAttribute('data-theme') === 'dark';
  return {
    text: isDark ? '#94B5AC' : '#4B635E',
    grid: isDark ? 'rgba(148, 181, 172, 0.14)' : 'rgba(11, 31, 28, 0.08)'
  };
}

export async function renderCashflowBarChart(canvasId, buckets, baseCurrency) {
  const canvas = document.getElementById(canvasId);
  if (!canvas) return;
  try {
    const Chart = await ensureChartJs();
    if (!canvas.isConnected) return;
    destroyChart(canvasId);
    const tc = getThemeColors();
    const chart = new Chart(canvas, {
      type: 'bar',
      data: {
        labels: buckets.map((b) => b.label),
        datasets: [
          { label: 'Income', data: buckets.map((b) => b.income), backgroundColor: '#10B981', borderRadius: 6, maxBarThickness: 28 },
          { label: 'Expenses', data: buckets.map((b) => b.expense), backgroundColor: '#FB7185', borderRadius: 6, maxBarThickness: 28 }
        ]
      },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        plugins: {
          legend: { labels: { color: tc.text, usePointStyle: true } },
          tooltip: {
            callbacks: {
              label: (ctx) => `${ctx.dataset.label}: ${formatCompact(ctx.parsed.y, baseCurrency)}`
            }
          }
        },
        scales: {
          x: { ticks: { color: tc.text }, grid: { display: false } },
          y: {
            beginAtZero: true,
            ticks: { color: tc.text, callback: (v) => formatCompact(v, baseCurrency) },
            grid: { color: tc.grid }
          }
        }
      }
    });
    instances.set(canvasId, chart);
  } catch (err) {
    console.warn(err.message);
  }
}

export async function renderCategoryDoughnutChart(canvasId, breakdown, baseCurrency) {
  const canvas = document.getElementById(canvasId);
  if (!canvas || !breakdown.length) return;
  try {
    const Chart = await ensureChartJs();
    if (!canvas.isConnected) return;
    destroyChart(canvasId);
    const tc = getThemeColors();
    const top = breakdown.slice(0, 8);
    const chart = new Chart(canvas, {
      type: 'doughnut',
      data: {
        labels: top.map((c) => c.name),
        datasets: [{
          data: top.map((c) => c.amount),
          backgroundColor: top.map((_, i) => CHART_COLORS[i % CHART_COLORS.length]),
          borderWidth: 0
        }]
      },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        cutout: '64%',
        plugins: {
          legend: { position: 'bottom', labels: { color: tc.text, usePointStyle: true, padding: 12 } },
          tooltip: {
            callbacks: {
              label: (ctx) => `${ctx.label}: ${formatCompact(ctx.parsed, baseCurrency)}`
            }
          }
        }
      }
    });
    instances.set(canvasId, chart);
  } catch (err) {
    console.warn(err.message);
  }
}
