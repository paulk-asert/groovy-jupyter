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
// How busy the machine and the kernel are, as monitor: monitor.now(), monitor.show() for a live panel, monitor.during { ... } for some code
//
// It downloads nothing. CPU and memory come from JMX, which is part of the JDK. The GPU's use comes from macOS's ioreg, from Windows'
// performance counters for any make, or from NVIDIA's nvidia-smi. There are no figures for a Mac's Neural Engine, whose power only root can read.

// %% settings
setting 'every', 'how often to take a reading while a cell runs, in seconds', initial: 1, live: true

// %%
provides 'monitor'

// %%
import groovyx.jupyter.GroovyDisplays

/** Windows' own counters, as Task Manager shows, from a PowerShell that runs as long as the kernel does: starting one takes a second. */
class WindowsCounters {
    // Without a double quote, which wouldn't survive the command line. The counter for a busy GPU moves in lumps, so a reading takes
    // no more than its time's worth, and leaves the rest for the next. Adapters come from a list without an NPU, less Microsoft's software one
    private static final String SCRIPT = '''
$ErrorActionPreference = 'Stop'
[Threading.Thread]::CurrentThread.CurrentCulture = [Globalization.CultureInfo]::InvariantCulture
$gpus = @{}
foreach ($k in Get-ChildItem HKLM:\\SOFTWARE\\Microsoft\\DirectX -ErrorAction SilentlyContinue) {
    $g = Get-ItemProperty $k.PSPath
    if ($g.AdapterLuid -and -not ($g.VendorId -eq 0x1414 -and $g.DeviceId -eq 0x8C)) {
        $l = [long]$g.AdapterLuid
        $gpus['luid_0x{0:X8}_0x{1:X8}' -f ($l -shr 32), ($l -band 0xFFFFFFFFL)] = $g
    }
}
$eng = New-Object Diagnostics.PerformanceCounterCategory 'GPU Engine'
$mem = New-Object Diagnostics.PerformanceCounterCategory 'GPU Adapter Memory'
$old = $null; $was = 0L; $owed = @{}; $started = $false; $ask = ''
while ($true) {
    $line = @()
    try {
        $new = @{}; $now = 0L
        foreach ($i in $eng.ReadCategory()['Utilization Percentage'].Values) {
            $v = $i.RawValue
            if ($v -eq 0) { continue }
            $n = $i.InstanceName; $p = $n.Split('_'); $a = 'luid_' + $p[3] + '_' + $p[4]
            if (-not $gpus.ContainsKey($a)) { continue }
            $new[$n] = $v; $now = $i.Sample.TimeStamp100nSec
            if ($null -ne $old) {
                $d = $v - [long]$old[$n]
                if ($d -gt 0) {
                    $owed['all ' + $a + $p[8]] += $d
                    if ($p[1] -eq $kernelPid) { $owed['own ' + $a + $p[8]] += $d }
                }
            }
        }
        if (-not $now) { $now = [DateTime]::UtcNow.ToFileTimeUtc() }
        if ($ask -eq 'fresh') { $owed.Clear() }
        $use = @{ all = 0.0; own = 0.0 }
        if ($was) {
            $t = [Math]::Max(1L, $now - $was)
            foreach ($e in @($owed.Keys)) {
                $take = [Math]::Min($t, $owed[$e]); $owed[$e] -= $take; $w = $e.Substring(0, 3)
                $use[$w] = [Math]::Max($use[$w], 100.0 * $take / $t)
            }
        }
        $old = $new; $was = $now
        if ($started) {
            $r = $mem.ReadCategory(); $used = 0L; $size = 0L; $names = @()
            foreach ($i in $r['Shared Usage'].Values) {
                $g = $gpus[($i.InstanceName -replace '_phys_[0-9]+$', '')]
                if (-not $g) { continue }
                $names += $g.Description
                if ($g.DedicatedVideoMemory -ge 1GB) { $used += $r['Dedicated Usage'][$i.InstanceName].RawValue; $size += $g.DedicatedVideoMemory }
                else { $used += $i.RawValue; $size += $g.SharedSystemMemory }
            }
            if ($names) { $line = $use.all.ToString('0.0'), $use.own.ToString('0.0'), $used, $size, ($names -join ' and ') }
        }
    } catch { }
    if ($started) {
        $set = try { [Diagnostics.Process]::GetProcessById($kernelPid).WorkingSet64 } catch { '' }
        [Console]::Out.WriteLine((@($set) + $line) -join [char]9)
    }
    $started = $true
    $ask = [Console]::In.ReadLine()
    if ($null -eq $ask) { break }
}
'''
    private final java.util.concurrent.BlockingQueue<String> answers = new java.util.concurrent.LinkedBlockingQueue<>()
    private final long pid
    private Process process
    private boolean answered
    private boolean failed
    private int unread // more than one if a reading was interrupted
    private final long began = System.nanoTime()

    WindowsCounters(long pid) {
        this.pid = pid
        try {
            process = new ProcessBuilder('powershell.exe', '-NoProfile', '-NonInteractive', '-Command', "\$kernelPid = $pid\n".toString() + SCRIPT)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start() // which stops when the kernel does, as its input ends
            Thread.startDaemon('monitor-windows') {
                try {
                    process.inputStream.eachLine('UTF-8') { answers << it }
                } catch (IOException ignored) {
                }
                answers << '' // it has ended
            }
        } catch (IOException ignored) {
            failed = true
        }
    }

    /** So that the next reading's GPU use is since now, if PowerShell is ready, and without what's still owed from before if it's for new code. */
    void restart(boolean fresh) {
        if (answered) ask(fresh ? 'fresh' : 'read', false)
    }

    /** What the last line says, or null if there's no telling. PowerShell can take seconds to start, which only a patient reader waits for. */
    Map<String, Object> read(boolean patient) { ask('read', patient) }

    private Map<String, Object> ask(String what, boolean patient) {
        if (failed) return null
        String line = null
        try {
            if (answered || !unread) {
                process.outputStream.write((what + '\n').getBytes('UTF-8'))
                process.outputStream.flush()
                unread++
            }
            while (unread) {
                line = answers.poll(answered ? 5000 : patient ? 20_000 : 50, java.util.concurrent.TimeUnit.MILLISECONDS)
                if (line == null && !answered && !patient && System.nanoTime() - began < 20_000_000_000L) return null // still starting
                if (!line) break
                unread--
            }
        } catch (IOException ignored) {
            line = null
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt()
            return null // its answer is skipped next time
        }
        if (!line) {
            failed = true
            process.destroyForcibly()
            return null
        }
        answered = true
        parse(line)
    }

    static Map<String, Object> parse(String line) {
        def parts = line.split('\t')*.trim()
        [kernelMemory: parts[0] ? parts[0].toLong() : null] + (parts.size() < 6 ? [:] :
                [gpu: parts[1].toDouble(), kernelGpu: parts[2].toDouble(), memory: MonitorSource.gb(parts[3].toLong()),
                 total: MonitorSource.gb(parts[4].toLong()) ?: null, name: parts[5]])
    }
}

/** What the machine and this kernel are doing: percentages are of the whole machine, and memory is in GB (1024 MB). */
class MonitorSource {
    private static final double GB = 1024d ** 3
    private final os = java.lang.management.ManagementFactory.operatingSystemMXBean
    private final heap = java.lang.management.ManagementFactory.memoryMXBean
    private final long pid = ProcessHandle.current().pid()
    private final String system = System.getProperty('os.name').toLowerCase(Locale.ROOT)
    private final Set<String> missing = []
    private final WindowsCounters windows = system.startsWith('windows') ? new WindowsCounters(pid) : null
    private long cpuTime
    private long asked
    volatile String gpuName
    volatile Double gpuTotal

    /** The least time for a figure for the CPU. On Windows the JDK looks twice a second at most, and says 0 until it has. */
    int getSettleMillis() { windows ? 600 : 100 }

    int getCores() { os.availableProcessors }

    double getHeapMax() { Runtime.runtime.maxMemory() / GB }

    double getMemoryTotal() { os.totalMemorySize / GB }

    /** CPU use is since the last reading, or this. */
    synchronized void restart(boolean fresh = false) {
        windows?.restart(fresh)
        os.cpuLoad
        cpuTime = os.processCpuTime
        asked = System.nanoTime()
    }

    synchronized Map<String, Object> read(boolean patient = false) {
        long time = os.processCpuTime
        long now = System.nanoTime()
        double load = os.cpuLoad
        double kernel = 100d * (time - cpuTime) / Math.max(1L, now - asked) / cores
        cpuTime = time
        asked = now
        def counters = windows?.read(patient)
        Map<String, Object> reading = [time     : java.time.LocalTime.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS),
                                       cpu      : cpu(load),
                                       kernelCpu: time >= 0 ? percent(kernel) : null,
                                       memory   : gb(memoryUsed()), kernelMemory: gb(counters ? counters.kernelMemory : kernelMemory()), heap: gb(heap.heapMemoryUsage.used)]
        reading + gpu(counters)
    }

    /** Milliseconds the program has been stopped for garbage collection. The rest is done as it runs. */
    static long getPaused() {
        java.lang.management.ManagementFactory.garbageCollectorMXBeans.findAll { !(it.name =~ /Cycles|Concurrent/) }
                .collect { Math.max(0L, it.collectionTime) }.sum(0L) as long
    }

    /** All that the kernel's process has, such as native libraries' memory, and not only the heap. */
    private Long kernelMemory() {
        if (system.startsWith('linux')) return kilobytes(new File('/proc/self/status'), 'VmRSS')
        if (system.startsWith('mac')) return run('ps', '-o', 'rss=', '-p', pid.toString())?.trim()?.toLong()?.multiply(1024L)
        null
    }

    /** Without what the system only keeps in case it's wanted again, such as files it has read, which JMX counts on a Mac and on Linux. */
    private Long memoryUsed() {
        Long total = os.totalMemorySize
        if (system.startsWith('mac')) {
            def used = macMemory(run('vm_stat'))
            if (used != null) return used
        } else if (system.startsWith('linux')) {
            def info = new File('/proc/meminfo')
            def available = kilobytes(info, 'MemAvailable')
            // a container's total is its own limit, where this file has the whole machine's
            if (available != null && kilobytes(info, 'MemTotal') == total) return total - available
        }
        total - os.freeMemorySize
    }

    private static Long kilobytes(File file, String name) {
        try {
            def line = file.readLines().find { it.startsWith(name + ':') }
            line ? line.replaceAll(/\D/, '').toLong() * 1024 : null
        } catch (IOException ignored) {
            null
        }
    }

    /** What Activity Monitor calls Memory Used. */
    static Long macMemory(String vmStat) {
        def size = vmStat =~ /page size of (\d+) bytes/
        if (!size) return null
        def pages = { String name ->
            def found = vmStat =~ /(?m)^${name}:\s+(\d+)/
            found ? found[0][1].toLong() : 0L
        }
        (pages('Anonymous pages') - pages('Pages purgeable') + pages('Pages wired down') + pages('Pages occupied by compressor')) * size[0][1].toLong()
    }

    /** The whole machine's use of it, and this kernel's where the system says. */
    private Map<String, Object> gpu(Map<String, Object> counters) {
        def found = counters?.name ? counters : system.startsWith('mac') ? settledMacGpu { run('ioreg', '-r', '-d', '1', '-w', '0', '-c', 'IOAccelerator') } :
                nvidiaGpu(run('nvidia-smi', '--query-gpu=utilization.gpu,memory.used,memory.total,name', '--format=csv,noheader,nounits'))
        if (found?.name) gpuName = found.name
        if (found?.total) gpuTotal = found.total
        [gpu: found?.gpu] + (windows ? [kernelGpu: found?.kernelGpu] : [:]) + [gpuMemory: found?.memory]
    }

    /**
     * macOS gives the use since anyone last asked, which is 0 if some other program did so a moment ago. So 0 is only believed if it's
     * the answer again a little later.
     */
    static Map<String, Object> settledMacGpu(Closure<String> ask) {
        def found = macGpu(ask())
        if (found?.gpu != 0d) return found
        Thread.sleep(120)
        macGpu(ask()) ?: found
    }

    static Map<String, Object> macGpu(String ioreg) {
        def use = ioreg =~ /"Device Utilization %"=(\d+)/
        if (!use) return null
        def memory = ioreg =~ /"In use system memory"=(\d+)/
        def name = ioreg =~ /"model" = "([^"]+)"/
        [gpu: use[0][1].toDouble(), memory: memory ? gb(memory[0][1].toLong()) : null, name: name ? name[0][1] : null]
    }

    /** The busiest one's use, and the memory of them all. */
    static Map<String, Object> nvidiaGpu(String csv) {
        def gpus = csv?.readLines()?.collect { it.split(/,/, 4)*.trim() }?.findAll { it.size() == 4 && it[0].isNumber() }
        if (!gpus) return null
        def sum = { int i -> gpus.every { it[i].isNumber() } ? gb((gpus.sum { it[i].toDouble() } * 1024 * 1024) as long) : null }
        [gpu: gpus.collect { it[0].toDouble() }.max(), memory: sum(1), total: sum(2), name: gpus[0][3] + (gpus.size() > 1 ? " and ${gpus.size() - 1} more" : '')]
    }

    /** What a command writes, or null if it isn't there, fails or takes too long, and then it isn't tried again. */
    private String run(String... command) {
        if (command[0] in missing) return null
        String text = null
        try {
            def process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            process.outputStream.close()
            def output = new java.util.concurrent.FutureTask<String>({ process.inputStream.getText('UTF-8') } as java.util.concurrent.Callable<String>)
            Thread.startDaemon('monitor-' + command[0]) { output.run() }
            try {
                text = output.get(5, java.util.concurrent.TimeUnit.SECONDS)
                if (!process.waitFor(1, java.util.concurrent.TimeUnit.SECONDS) || process.exitValue() != 0) text = null
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt()
                return null
            } finally {
                process.destroyForcibly()
            }
        } catch (IOException | java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException ignored) {
        }
        if (text == null) missing << command[0]
        text
    }

    /**
     * Null for NaN or a negative, when it isn't known, and for nothing at all, which can't be so while this runs: it's what
     * the JDK says when it's asked again before the system has counted any more, as a Mac may not have for half a second.
     */
    static Double cpu(double load) { load > 0 ? percent(load * 100) : null }

    private static Double percent(double value) { Math.min(100d, Math.max(0d, value)).round(1) }

    static Double gb(Long bytes) { bytes == null ? null : (bytes / GB).toDouble().round(2) }
}

/** One table of figures and their charts, redrawn in place. */
class MonitorPanel {
    static final int POINTS = 120
    private static final int WIDTH = 200
    private static final int HEIGHT = 24
    private static final int ROW = 32
    private final String id = UUID.randomUUID().toString()
    private final MonitorSource source
    private final int keep // the latest so many readings, or 0 for all of them
    private final List<Map<String, Object>> readings = []
    private boolean shown

    MonitorPanel(MonitorSource source, int keep) {
        this.source = source
        this.keep = keep
    }

    synchronized void add(Map<String, Object> reading) {
        readings << reading
        if (keep && readings.size() > keep) readings.remove(0)
    }

    /** A table in the page's own colours, or a picture to keep, as JupyterLab leaves charts out of a table in an untrusted notebook. */
    synchronized void draw(String note, boolean picture = false) {
        def kernel = org.dflib.jjava.jupyter.kernel.BaseKernel.notebookKernel()
        def data = new org.dflib.jjava.jupyter.kernel.display.DisplayData(text(note))
        if (picture) {
            data.putSVG(svg(note))
            data = kernel.renderer.render(data) // which adds a PNG
        } else {
            data.putHTML(html(note))
        }
        data.setDisplayId(id)
        if (shown) {
            kernel.getIO().display.updateDisplay(data)
        } else {
            kernel.display(data)
            shown = true
        }
    }

    private List<Map<String, Object>> rows() {
        def percent = { "${Math.round(it)}%".toString() }
        def gb = { it < 10 ? String.format(Locale.ROOT, '%.1f GB', it) : "${Math.round(it)} GB".toString() }
        def of = { double max -> { value -> "${gb(value)} of ${gb(max)}".toString() } }
        double machine = source.memoryTotal
        [[name: 'CPU, whole machine', key: 'cpu', max: 100d, show: percent],
         [name: 'CPU, this kernel', key: 'kernelCpu', max: 100d, show: percent],
         [name: 'Memory, whole machine', key: 'memory', max: machine, show: of(machine)],
         [name: 'Memory, this kernel', key: 'kernelMemory', max: machine, show: gb],
         [name: "Kernel's heap", key: 'heap', max: source.heapMax, show: of(source.heapMax)],
         [name: 'GPU, whole machine', key: 'gpu', max: 100d, show: percent],
         [name: 'GPU, this kernel', key: 'kernelGpu', max: 100d, show: percent],
         [name: 'GPU memory', key: 'gpuMemory', max: source.gpuTotal ?: machine, show: source.gpuTotal ? of(source.gpuTotal) : gb]
        ].collect { row -> row + [values: readings.collect { it[row.key] }] }
                .findAll { row -> row.values.any { it != null } }
                .collect { row -> row + [now: row.show(row.values.findAll { it != null }.last()), most: row.show(row.values.findAll { it != null }.max())] }
    }

    synchronized String text(String note) {
        (rows().collect { "$it.name: $it.now, at most $it.most" } + note).join('\n')
    }

    synchronized String html(String note) {
        def body = rows().collect { row ->
            def chart = "<svg width=\"$WIDTH\" height=\"$HEIGHT\" role=\"img\" aria-label=\"${GroovyDisplays.escape(row.name)} over time\" style=\"display:block\">" +
                    chart(row.values, row.max) + '</svg>'
            '<tr>' + [GroovyDisplays.escape(row.name), chart, row.now, row.most]
                    .collect { "<td style=\"text-align:left;white-space:nowrap\">$it</td>" }.join() + '</tr>'
        }.join()
        def head = ['', 'Over time', 'Latest', 'Most'].collect { "<th style=\"text-align:left\">$it</th>" }.join()
        (body ? "<table><thead><tr>$head</tr></thead><tbody>$body</tbody></table>" : '') + "<small>${GroovyDisplays.escape(note)}</small>"
    }

    synchronized String svg(String note) {
        def places = [6, 166, 380, 489]
        def text = { x, y, words, more = '' -> "<text x=\"$x\" y=\"$y\"$more>${GroovyDisplays.escape(words.toString())}</text>" }
        def lines = rows()
        int height = lines ? 60 + lines.size() * ROW : 26
        def body = lines.withIndex().collect { row, i ->
            int top = 32 + i * ROW
            (i % 2 ? "<rect x=\"0\" y=\"$top\" width=\"600\" height=\"$ROW\" fill=\"#f5f5f5\"/>" : '') +
                    text(places[0], top + 21, row.name) + text(places[2], top + 21, row.now) + text(places[3], top + 21, row.most) +
                    "<g transform=\"translate(${places[1]} ${top + 4})\">${chart(row.values, row.max)}</g>"
        }.join()
        def head = lines ? [1: 'Over time', 2: 'Latest', 3: 'Most'].collect { i, name -> text(places[i], 21, name, ' font-weight="bold"') }.join() : ''
        "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"600\" height=\"$height\" viewBox=\"0 0 600 $height\" font-family=\"Helvetica, Arial, sans-serif\" font-size=\"13\" fill=\"#222\">" +
                "<rect width=\"600\" height=\"$height\" fill=\"white\"/>" + head + body + text(places[0], height - 9, note, ' font-size="12"') + '</svg>'
    }

    /** From nothing to all there is, so that a high line means nearly full. */
    private static String chart(List<Double> values, double max) {
        // the most in each part, so that a short burst in a long run still shows
        def points = values.size() <= POINTS ? values : (0..<POINTS).collect { i ->
            values.subList((i * values.size()).intdiv(POINTS) as int, ((i + 1) * values.size()).intdiv(POINTS) as int).findAll { it != null }.max()
        }
        def number = { String.format(Locale.ROOT, '%.1f', it as double) }
        List<List<String>> places = []
        points.eachWithIndex { value, i ->
            if (value != null) {
                double x = points.size() == 1 ? WIDTH - 4 : 4 + i * (WIDTH - 8) / (points.size() - 1)
                places << [number(x), number(HEIGHT - 2 - Math.min(1d, value / max) * (HEIGHT - 5))]
            }
        }
        def blue = '#338ced' // clear on a light page and a dark one
        def floor = HEIGHT - 1
        def line = places*.join(',').join(' ')
        def marks = places.size() == 1 ? '' :
                "<polygon points=\"${places[0][0]},$floor $line ${places[-1][0]},$floor\" fill=\"$blue\" fill-opacity=\"0.15\"/>" +
                        "<polyline points=\"$line\" fill=\"none\" stroke=\"$blue\" stroke-width=\"2\" stroke-linejoin=\"round\" stroke-linecap=\"round\"/>"
        "<line x1=\"0\" y1=\"$floor\" x2=\"$WIDTH\" y2=\"$floor\" stroke=\"#808080\" stroke-opacity=\"0.5\"/>" + marks +
                "<circle cx=\"${places[-1][0]}\" cy=\"${places[-1][1]}\" r=\"3\" fill=\"$blue\"/>"
    }
}

/** Takes readings while a cell runs, if something is watching, and at no other time. */
class MonitorSupport implements groovyx.jupyter.CellListener {
    private static final int FIRST_MS = 500 // so that quick cells cost nothing
    private static final int KEPT = 3600
    private final MonitorSource source = new MonitorSource()
    private final List<Map<String, Object>> kept = []
    private final List<MonitorPanel> watching = []
    private final Map<MonitorPanel, Long> began = [:] // those to redraw as they go, that aren't the panel
    private final java.util.concurrent.ScheduledExecutorService timer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { task ->
        def thread = new Thread(task, 'monitor')
        thread.daemon = true
        thread
    }
    private MonitorPanel panel
    private java.util.concurrent.ScheduledFuture<?> ticks
    private boolean running
    private double every = 1

    synchronized double getEvery() { every }

    synchronized void setEvery(double seconds) {
        if (!(seconds >= 0.1d && seconds <= 3600d)) {
            throw new IllegalArgumentException("monitor's every is a number of seconds from 0.1 to 3600, not $seconds")
        }
        every = seconds
        if (ticks) begin()
    }

    /** A table of what's being used. It takes a quarter of a second or more, to see how busy the CPU is. */
    List<Map<String, Object>> now() {
        def reading = look(250)
        def percent = { it == null ? null : "${Math.round(it)}%".toString() }
        def gb = { it == null ? null : String.format(Locale.ROOT, '%.1f GB', it) }
        [['CPU, whole machine', percent(reading.cpu), "$source.cores cores"],
         ['CPU, this kernel', percent(reading.kernelCpu), "$source.cores cores"],
         ['Memory, whole machine', gb(reading.memory), gb(source.memoryTotal)],
         ['Memory, this kernel', gb(reading.kernelMemory), gb(source.memoryTotal)],
         ["Kernel's heap", gb(reading.heap), gb(source.heapMax)],
         ['GPU, whole machine', percent(reading.gpu), source.gpuName ?: ''],
         ['GPU, this kernel', percent(reading.kernelGpu), source.gpuName ?: ''],
         ['GPU memory', gb(reading.gpuMemory), source.gpuTotal ? gb(source.gpuTotal) : "the machine's memory"]
        ].findAll { it[1] != null }.collect { [what: it[0], used: it[1], of: it[2].toString()] }
    }

    /** A panel that follows every cell from now on. Calling it again moves it, and the old one stays as it was. */
    void show() {
        def added = new MonitorPanel(source, 60)
        def reading = look(100)
        added.add(reading)
        synchronized (this) {
            keep(reading)
            if (panel) watching.remove(panel)
            panel = added
            watching << added
            added.draw(waiting())
            if (running) begin()
        }
    }

    /** The panel stays as it is. */
    synchronized void stop() {
        if (panel) {
            watching.remove(panel)
            panel.draw('Stopped. monitor.show() starts another')
            panel = null
        }
        if (!watching) end()
    }

    /** Runs some code and gives its result, showing what's used as it goes, and leaving charts of it all. */
    def during(Closure<?> code) {
        def mine = new MonitorPanel(source, 0)
        def kernel = org.dflib.jjava.jupyter.kernel.BaseKernel.notebookKernel()
        // what a widget shows is replaced whole once it's ready, so there it's drawn once, at the end
        boolean live = !(kernel instanceof groovyx.jupyter.GroovyKernel && kernel.isCapturing())
        synchronized (this) {
            watching << mine
            begin()
            if (live) began[mine] = System.nanoTime()
        }
        long paused = MonitorSource.paused
        long start = System.nanoTime() // not before, as getting ready can take a while the first time
        try {
            code.call()
        } finally {
            boolean interrupted = Thread.interrupted() // or it would stop what's left to do here
            double seconds = (System.nanoTime() - start) / 1e9d
            double stopped = (MonitorSource.paused - paused) / 1000d
            def reading = source.read()
            synchronized (this) {
                keep(reading)
                watching*.add(reading)
                watching.remove(mine)
                began.remove(mine)
                if (!watching) end()
            }
            mine.draw(String.format(Locale.ROOT, 'Ran for %.1f s, %.1f s of it stopped for garbage collection', seconds, stopped), true)
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    /** What's been read, the latest last, for up to an hour of cells at one a second: to chart, or show as a table. */
    synchronized List<Map<String, Object>> getReadings() { new ArrayList<>(kept) }

    synchronized void started() {
        running = true
        if (panel) begin()
    }

    synchronized void finished() {
        running = false
        end()
        panel?.draw(waiting())
    }

    private Map<String, Object> look(int millis) {
        source.restart()
        Thread.sleep(Math.max(millis, source.settleMillis))
        source.read(true)
    }

    private void begin() {
        end()
        source.restart(true)
        long millis = Math.round(every * 1000)
        ticks = timer.scheduleWithFixedDelay({ tick() } as Runnable, Math.min(Math.max(FIRST_MS, source.settleMillis), millis), millis, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private void end() {
        ticks?.cancel(false)
        ticks = null
    }

    private void tick() {
        try {
            def reading = source.read()
            synchronized (this) {
                if (!ticks) return // the cell has ended
                keep(reading)
                for (each in watching) {
                    each.add(reading)
                    if (each.is(panel)) {
                        each.draw('A cell is running')
                    } else if (began.containsKey(each)) {
                        each.draw("Running for ${((System.nanoTime() - began[each]) / 1e9d) as long} s")
                    }
                }
            }
        } catch (Exception e) { // which would end the readings without a word
            System.err.println "monitor: couldn't take a reading: $e"
        }
    }

    private void keep(Map<String, Object> reading) {
        kept << reading
        if (kept.size() > KEPT) kept.remove(0)
    }

    private static String waiting() {
        "As it was at ${java.time.LocalTime.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS)}. It updates while a cell runs"
    }

    String toString() { 'how busy the machine and the kernel are: now(), show(), stop(), during { ... } and readings' }
}

def support = new MonitorSupport()
setting 'every', get: { support.every }, set: { support.every = it as double }
groovyx.jupyter.GroovyEvaluator.current().addCellListener(support)
monitor = support
"monitor.now() shows what's in use, monitor.show() follows it as cells run, and monitor.during { ... } charts it for some code"
