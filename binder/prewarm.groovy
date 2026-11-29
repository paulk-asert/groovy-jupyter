// Pre-warms the Grape cache at Binder image-build time for the headline
// notebooks (whisky, iris and houseprices use Smile 7 and its Vega-Lite plots).
@Grab('com.github.haifengl:smile-core:7.3.0')
@Grab('com.github.haifengl:smile-plot:7.3.0')
@Grab('org.slf4j:slf4j-simple:2.0.20')
import smile.clustering.KMeans
import smile.plot.vega.View

println "Grape cache warmed: ${KMeans.name} and ${View.name} resolvable"
