package dev.armbat
fun main() {
 val a = PerformanceSample(1000,100,10,20)
 val b = PerformanceSample(2000,1600,70,80).ratesSince(a)!!
 check(b.fps == 60.0 && b.cpuPercent == 150.0 && !b.estimated)
 check(PerformanceSample(2000,100,10,20).ratesSince(a)!!.frameMs == null)
 check(PerformanceSample(2000,100,10,50).ratesSince(a)!!.estimated)
 check(a.ratesSince(a) == null)
 println("PerformanceSample: PASS")
}
