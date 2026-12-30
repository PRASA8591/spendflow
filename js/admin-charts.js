/**
 * PrasaTek SpendFlow — Admin Control Center Real-Data Charts (lazy Chart.js)
 * Renders ONLY real server-aggregated data — zero fake or placeholder series.
 */

import { destroyChart, ensureChartJs } from './charts.js';

function getThemeColors() {
  const isDark = document.documentElement.getAttribute('data-theme') === 'dark';
  return {
    text: isDark ? '#94B5AC' : '#4B635E',
    grid: isDark ? 'rgba(148, 181, 172, 0.14)' : 'rgba(11, 31, 28, 0.08)'
  };
}

export async function renderAdminRegistrationChart(canvasId, series = []) {
  const canvas = document.getElementById(canvasId);
  if (!canvas || !series.length) return;
  try {
    const Chart = await ensureChartJs();
    if (!canvas.isConnected) return;
    destroyChart(canvasId);
    const tc = getThemeColors();
    new Chart(canvas, {
      type: 'line',
      data: {
        labels: series.map((s) => s.date.slice(5)),
        datasets: [{
          label: 'New Registrations',
          data: series.map((s) => s.count),
          borderColor: '#059669',
          backgroundColor: 'rgba(16, 185, 129, 0.14)',
          borderWidth: 2,
          fill: true,
          tension: 0.35,
          pointRadius: 3,
          pointBackgroundColor: '#059669'
        }]
      },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        plugins: {
          legend: { display: false },
          tooltip: { mode: 'index', intersect: false }
        },
        scales: {
          x: { ticks: { color: tc.text, maxRotation: 0 }, grid: { display: false } },
          y: { beginAtZero: true, ticks: { color: tc.text, precision: 0 }, grid: { color: tc.grid } }
        }
      }
    });
  } catch (err) {
    console.warn('Admin registration chart unavailable:', err?.message);
  }
}

export async function renderAdminRoleChart(canvasId, roleCounts = {}) {
  const canvas = document.getElementById(canvasId);
  const entries = Object.entries(roleCounts).filter(([, v]) => v > 0);
  if (!canvas || !entries.length) return;
  try {
    const Chart = await ensureChartJs();
    if (!canvas.isConnected) return;
    destroyChart(canvasId);
    const tc = getThemeColors();
    const palette = ['#047857', '#2563EB', '#D97706', '#64748B', '#7C3AED', '#E11D48'];
    new Chart(canvas, {
      type: 'doughnut',
      data: {
        labels: entries.map(([k]) => k),
        datasets: [{
          data: entries.map(([, v]) => v),
          backgroundColor: entries.map((_, i) => palette[i % palette.length]),
          borderWidth: 0
        }]
      },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        cutout: '62%',
        plugins: {
          legend: { position: 'bottom', labels: { color: tc.text, usePointStyle: true, boxWidth: 10 } }
        }
      }
    });
  } catch (err) {
    console.warn('Admin role chart unavailable:', err?.message);
  }
}
