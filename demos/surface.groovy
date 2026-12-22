// %demo height=620 typing=20
// %%
profile 'plotly'
// %% wait=.js-plotly-plot drag=.js-plotly-plot:-180,120 pause=1500
z = (0..60).collect { i -> (0..60).collect { j ->
  def r = Math.hypot(i - 30, j - 30) / 3
  Math.cos(r) * Math.exp(-r / 5)
} }
displayPlotly([type: 'surface', z: z, showscale: false],
              [height: 380])
HIDDEN
