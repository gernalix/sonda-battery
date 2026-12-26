package io.github.gernalix.sonda.core

const val EPOCH = 1_780_000_000_000L

fun sample(n: Long = 0, rate: Long = 100_000): Sample = Sample(
    EPOCH + n * HOUR, (1 + n) * HOUR, HOUR + n * 600_000, 1, (90 - n * 2).toInt(),
    4_000_000 - n * rate, -126_000, 4100, 265, false, false, Link.WIFI,
    wifiSignal = 3, os = "16",
)

fun stats(n: Int = 1, energy: Double = 10.0, variant: String? = "1.0"): Snapshot = Snapshot(
    EPOCH, n * HOUR, n * HOUR, n * HOUR, listOf(
        Consumer(10101, listOf("org.example.app"), variant, energy, n * 10_000L, n * 30_000L,
            processes = listOf(ProcessCpu("org.example.app:sync", n * 4600L)))
    ), Origin.SHIZUKU, "16", sample().context,
)

val report = """
9,0,i,vers,36,212,15,16
9,0,i,uid,10101,org.example.notes
9,0,i,uid,10101,org.example.shared
9,0,l,bt,1,3600000,12345,3700000,13345,$EPOCH,3300000,2120,4500,-1,-1,0
9,0,l,pwi,screen,400
9,10101,l,pwi,uid,12.34,0,1.05,19.5
9,10101,l,cpu,1010,3490,123
9,10101,l,awl,12000,500
9,10101,l,wl,ignored,37374,p,10
9,10101,l,jb,"name,comma",450,6
9,10101,l,jb,"other",550,2
9,10101,l,wua,tag,9
9,10101,l,wua,another tag,2
9,10101,l,nt,100,200,300,400,0,0
9,10101,l,sr,-10000,27000,3
9,10101,l,blem,7000
9,10101,l,fg,7900,5
9,10101,l,pr,"org.example.notes:sync",1000,700,400,2,0,0
9,10101,u,pwi,uid,400.0
9,10101,l,unknown,future,7
""".trimIndent()
