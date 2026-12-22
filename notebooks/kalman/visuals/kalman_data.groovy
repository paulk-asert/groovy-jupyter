/*
 *  Licensed to the Apache Software Foundation (ASF) under one
 *  or more contributor license agreements.  See the NOTICE file
 *  distributed with this work for additional information
 *  regarding copyright ownership.  The ASF licenses this file
 *  to you under the Apache License, Version 2.0 (the
 *  "License"); you may not use this file except in compliance
 *  with the License.  You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing,
 *  software distributed under the License is distributed on an
 *  "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 *  KIND, either express or implied.  See the License for the
 *  specific language governing permissions and limitations
 *  under the License.
 */

// The turnip and kart runs from ../../kalman.ipynb, as a script, writing kalman-data.json for the
// blog post visuals: groovy kalman_data.groovy (JDK 21+, for Hipparchus 5)

@Grab('org.hipparchus:hipparchus-filtering:5.0')
import org.hipparchus.filtering.kalman.*
import org.hipparchus.filtering.kalman.linear.*
import org.hipparchus.filtering.kalman.unscented.*
import org.hipparchus.linear.*
import org.hipparchus.util.MerweUnscentedTransform
import static java.lang.Math.*

RealMatrix matrix(List<List<Number>> rows) { MatrixUtils.createRealMatrix(rows as double[][]) }
RealMatrix diagonal(List<Number> values) { MatrixUtils.createRealDiagonalMatrix(values as double[]) }
RealVector vector(List<Number> values) { MatrixUtils.createRealVector(values as double[]) }
"Hipparchus ready"
class Sighting implements Measurement {
    double time
    RealVector value
    RealMatrix covariance
}

List<Sighting> watch(List<Map> track, double blur, long seed) {
    def random = new Random(seed)
    track.collect { p ->
        new Sighting(time: p.t, value: vector([p.x + blur * random.nextGaussian(), p.y + blur * random.nextGaussian()]),
                covariance: diagonal([blur**2, blur**2]))
    }
}

List<Map> points(List<Sighting> sightings) { sightings.collect { [t: it.time, x: it.value.getEntry(0), y: it.value.getEntry(1)] } }
List<Map> positions(List<ProcessEstimate> estimates) { estimates.collect { [t: it.time, x: it.state.getEntry(0), y: it.state.getEntry(1)] } }

List<Double> errors(List<Map> track, List<Map> truth) { [track, truth].transpose().collect { a, b -> hypot(a.x - b.x, a.y - b.y) } }
double rms(List<Map> track, List<Map> truth) { sqrt(errors(track, truth).collect { it * it }.average()) }
"helpers ready"
g = 9.81d
dt = 0.1d
flight = (0..101).collect { it * dt }.collect { t -> [t: t, x: 50 * t, y: 50 * t - g * t * t / 2] }
seen = watch(flight, 10, 42)
"${seen.size()} sightings, typically ${rms(points(seen), flight).round(1)} pixels from the truth"
LinearKalmanFilter linearFilter(ProcessEstimate start, double dt, double wobble, List<Number> acceleration) {
    def A = matrix([[1, 0, dt, 0], [0, 1, 0, dt], [0, 0, 1, 0], [0, 0, 0, 1]])
    def B = matrix([[dt**2 / 2, 0], [0, dt**2 / 2], [dt, 0], [0, dt]])
    def Q = (B * B.transpose()).scalarMultiply(wobble**2)
    def H = matrix([[1, 0, 0, 0], [0, 1, 0, 0]])
    def evolution = new LinearEvolution(A, B, vector(acceleration), Q, H)

    new LinearKalmanFilter(new CholeskyDecomposer(1e-15, 1e-15), { evolution } as LinearProcess, start)
}

start = new ProcessEstimate(0, seen[0].value.append(vector([0, 0])), diagonal([100, 100, 100**2, 100**2]))
filter = linearFilter(start, dt, 0.1, [0, -g])
smoother = new KalmanSmoother(new CholeskyDecomposer(1e-15, 1e-15))
filter.observer = smoother // notes each step, for later
estimates = [filter.corrected] + seen.tail().collect { filter.estimationStep(it) }
"sightings ${rms(points(seen), flight).round(1)} pixels out, filtered ${rms(positions(estimates), flight).round(1)}"
smoothed = smoother.backwardsSmooth()
legs = [[6, 0], [30, 9], [13, 0], [30, -9], [7, 0]] // seconds, and degrees a second
lap = [[t: 0d, x: 0d, y: 0d]]
heading = 0d
legs.each { seconds, degrees ->
    seconds.times {
        10.times { // small steps, so the true path is a smooth curve
            heading += toRadians(degrees) / 10
            def p = lap.last()
            lap << [t: p.t + 0.1d, x: p.x + 1.5 * cos(heading), y: p.y + 1.5 * sin(heading)]
        }
    }
}
circuit = (0..<lap.size()).step(10).collect { lap[it] } // once a second, as the minimap shows it
turns = legs.withIndex().findAll { leg, i -> leg[1] }.collect { leg, i -> [from: legs.take(i)*.first().sum(), to: legs.take(i + 1)*.first().sum()] }
blips = watch(circuit, 8, 7)
"${blips.size()} sightings, typically ${rms(points(blips), circuit).round(1)} pixels out"
turning = circuit.collect { p -> turns.any { p.t > it.from && p.t <= it.to } }
split = { List<Map> track ->
    def pairs = [track, circuit, turning].transpose()
    def part = { boolean wanted -> pairs.findAll { it[2] == wanted }.with { rms(it*.get(0), it*.get(1)) } }
    [overall: rms(track, circuit), straights: part(false), turns: part(true)]
}
departure = { List<Sighting> sightings -> sightings[5].value.subtract(sightings[0].value).mapDivide(5) } // velocity

linearTrack = { List<Sighting> sightings, double wobble ->
    def start = new ProcessEstimate(0, sightings[0].value.append(departure(sightings)), diagonal([64, 64, 3**2, 3**2]))
    def f = linearFilter(start, 1, wobble, [0, 0])
    positions([f.corrected] + sightings.tail().collect { f.estimationStep(it) })
}

wobbles = [0.1, 0.3, 1, 2, 3, 5, 10]
practice = (1..200).collect { seed -> watch(circuit, 8, 5000 + seed) }
bestWobble = wobbles.min { wobble -> practice.collect { rms(linearTrack(it, wobble), circuit) }.average() }
RealVector move(RealVector state, double dt) {
    def (x, y, speed, heading, turnRate) = state.toArray()
    double half = turnRate * dt / 2
    double chord = speed * dt * (abs(half) < 1e-9 ? 1 : sin(half) / half)
    vector([x + chord * cos(heading + half), y + chord * sin(heading + half), speed, heading + turnRate * dt, turnRate])
}

class CorneringKart implements UnscentedProcess<Sighting> {
    Closure<RealVector> motion
    RealMatrix noise // how far speed and turn rate may drift in a second

    UnscentedEvolution getEvolution(double previousTime, RealVector[] states, Sighting sighting) {
        new UnscentedEvolution(sighting.time, states.collect { motion(it, sighting.time - previousTime) } as RealVector[])
    }

    RealMatrix getProcessNoiseMatrix(double previousTime, RealVector predicted, Sighting sighting) { noise }

    RealVector[] getPredictedMeasurements(RealVector[] states, Sighting sighting) {
        states.collect { it.getSubVector(0, 2) } as RealVector[]
    }

    RealVector getInnovation(Sighting sighting, RealVector predictedSighting, RealVector predictedState, RealMatrix covariance) {
        sighting.value.subtract(predictedSighting)
    }
}

unscentedTrack = { List<Sighting> sightings ->
    def (dx, dy) = departure(sightings).toArray()
    def start = new ProcessEstimate(0, sightings[0].value.append(vector([hypot(dx, dy), atan2(dy, dx), 0])),
            diagonal([64, 64, 3**2, 0.2**2, 0.05**2]))
    def process = new CorneringKart(motion: this.&move, noise: diagonal([0.01, 0.01, 0.3**2, 0.01**2, toRadians(3)**2]))
    def f = new UnscentedKalmanFilter(new CholeskyDecomposer(1e-15, 1e-15), process, start, new MerweUnscentedTransform(5))
    positions([f.corrected] + sightings.tail().collect { f.estimationStep(it) })
}


linear = linearTrack(blips, bestWobble)
unscented = unscentedTrack(blips)
def est = { List<ProcessEstimate> es -> es.collect { e -> def c = e.covariance
    [t: e.time, x: e.state.getEntry(0), y: e.state.getEntry(1), cxx: c.getEntry(0,0), cxy: c.getEntry(0,1), cyy: c.getEntry(1,1)] } }
def out = [turnip: [truth: flight, seen: points(seen), filtered: est(estimates), smoothed: est(smoothed)],
           kart: [wobble: bestWobble, lap: lap, circuit: circuit, turns: turns, blips: points(blips), linear: linear, unscented: unscented,
                  rms: [sightings: rms(points(blips), circuit), linear: rms(linear, circuit), unscented: rms(unscented, circuit)]],
           turnipRms: [sightings: rms(points(seen), flight), filtered: rms(positions(estimates), flight), smoothed: rms(positions(smoothed), flight)]]
new File('kalman-data.json').text = groovy.json.JsonOutput.toJson(out)
println "wobble $bestWobble " + out.kart.rms + " " + out.turnipRms
