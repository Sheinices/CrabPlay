package org.crabplay.server

internal val localPorts = 1024..65535

// Keep automatic addresses stable for existing clients. An explicit preference
// is retried first on every start, even if a different server held it last time.
internal fun portCandidates(preferred: Int, previous: Int): List<Int> = buildList {
    if (preferred in localPorts) add(preferred)
    if (previous in localPorts) add(previous)
    add(8090)
    add(8091)
}.distinct()
