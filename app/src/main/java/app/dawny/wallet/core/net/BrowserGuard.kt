package app.dawny.wallet.core.net

/**
 * Whether it's safe to open web pages: Android has to be refusing this app UDP sockets, or a
 * page could use WebRTC to find the phone's real address. [DawnyApp][app.dawny.wallet.DawnyApp]
 * sets that up at launch. If it isn't in place, this tries once more; if that fails too, or
 * either call throws, the answer is no and the browser stays closed.
 */
internal fun safeToBrowse(isBlocked: () -> Boolean, block: () -> Boolean): Boolean =
    runCatching(isBlocked).getOrDefault(false) || runCatching(block).getOrDefault(false)
