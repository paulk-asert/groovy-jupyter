// %demo height=500 typing=35
// %%
profile 'widgets'
// %% wait=.noUi-handle drag=.noUi-handle:80,-95 pause=1500
interact(n: 1..10) { n ->
  (1..n).collect { [n: it, squared: it ** 2, cubed: it ** 3] }
}
