// Draws the dashboard charts from the JSON in #dashboard-charts' data-funnel / data-weekly
// attributes. Colors come from CSS custom properties, so the charts follow Pico's light/dark
// scheme; they are redrawn when the scheme changes.
(function () {
  "use strict";

  var root = document.getElementById("dashboard-charts");
  if (!root || typeof Chart === "undefined") {
    return;
  }

  var funnel = JSON.parse(root.dataset.funnel);
  var weekly = JSON.parse(root.dataset.weekly);
  var charts = [];

  function cssVar(name) {
    return getComputedStyle(document.documentElement).getPropertyValue(name).trim();
  }

  function axis(colors, extra) {
    var scale = {
      ticks: { color: colors.muted, precision: 0 },
      grid: { color: colors.grid },
      border: { color: colors.grid }
    };
    return Object.assign(scale, extra || {});
  }

  function draw() {
    charts.forEach(function (chart) { chart.destroy(); });
    var colors = {
      text: cssVar("--pico-color"),
      muted: cssVar("--pico-muted-color"),
      grid: cssVar("--pico-muted-border-color"),
      primary: cssVar("--app-chart-1"),
      secondary: cssVar("--app-chart-2")
    };
    Chart.defaults.color = colors.text;
    Chart.defaults.font.family = getComputedStyle(document.body).fontFamily;

    charts = [
      new Chart(document.getElementById("funnel-chart"), {
        type: "bar",
        data: {
          // Each stage label carries its count ("Applied  12"): Chart.js has no bar labels without a plugin.
          labels: funnel.labels.map(function (label, i) { return label + "  " + funnel.values[i]; }),
          datasets: [{ label: "Applications", data: funnel.values, backgroundColor: colors.primary,
            borderRadius: 4 }]
        },
        options: {
          indexAxis: "y",
          maintainAspectRatio: false,
          plugins: { legend: { display: false } },
          scales: { x: axis(colors, { beginAtZero: true }), y: axis(colors, { grid: { display: false } }) }
        }
      }),
      new Chart(document.getElementById("weekly-chart"), {
        type: "bar",
        data: {
          labels: weekly.labels,
          datasets: [
            { label: "Applied", data: weekly.applied, backgroundColor: colors.primary, borderRadius: 3 },
            { label: "Responses", data: weekly.responses, backgroundColor: colors.secondary, borderRadius: 3 }
          ]
        },
        options: {
          maintainAspectRatio: false,
          plugins: { legend: { labels: { color: colors.text } } },
          scales: { x: axis(colors, { grid: { display: false } }), y: axis(colors, { beginAtZero: true }) }
        }
      })
    ];
  }

  draw();
  var scheme = window.matchMedia("(prefers-color-scheme: dark)");
  if (scheme.addEventListener) {
    scheme.addEventListener("change", draw);
  }
})();
