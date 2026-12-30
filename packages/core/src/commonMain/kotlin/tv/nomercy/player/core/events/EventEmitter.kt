// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.events

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import tv.nomercy.player.core.errors.cleanedEvent

// Kotlin mirror of the web EventEmitter
// (packages/player-web/nomercy-player-core/src/adapters/event-bus/default.ts). Listeners
// are stored insertion-ordered per event name; emit() snapshots that list
// before iterating so an off() called from inside a handler takes effect on
// the next emit, not the one already in progress. E is a phantom marker
// echoing the web EventEmitter<E> brand — real payload typing comes from
// EventKey, never from E.
@Suppress("TooManyFunctions")
public class EventEmitter<E> {
	private class Listener(
		val userFn: Any,
		val invoke: (Any?) -> Unit,
	)

	private val listeners: MutableMap<String, MutableList<Listener>> = mutableMapOf()
	private val firehose: MutableList<(String, Any?) -> Unit> = mutableListOf()

	// Carries the calls. The list above only remembers who registered what, so
	// off() and a repeat on() work the same on any bus.
	private var bus: PlayerEventBus = MapEventBus()
	private var closed = false

	// The events being dispatched right now, outermost first, because a
	// listener that emits is inside two of them.
	//
	// What it is for: a before-listener deciding whether to allow an action
	// needs to know which chain it is inside. "Refuse a seek" and "refuse a
	// seek that came from the queue advancing to the next item" are different
	// rules, and without this the listener cannot tell them apart.
	//
	// A plain list, not a synchronised one. The player dispatches on one thread
	// by contract; a lock here would suggest it does not.
	private val dispatchStack: MutableList<String> = mutableListOf()

	// The stack is pushed and popped from whatever thread dispatched, and an
	// ArrayList is not safe under that. A bare isNotEmpty() check ahead of the
	// pop is check-then-act, which failed the same way one index later:/n    // `Index 28 out of bounds for length 28`.
	private val dispatchLock: SynchronizedObject = SynchronizedObject()

	// Guards listeners and firehose. Listeners run outside it, on a copy.
	private val listenersLock: SynchronizedObject = SynchronizedObject()

	// Called with (eventName, error) when a listener throws. Default is
	// swallow-and-continue, mirroring the web path's console.error; a host
	// wires this to its own logger. Never rethrown into the dispatch loop.
	public var onListenerError: ((eventName: String, error: Throwable) -> Unit)? = null

	public fun <T> on(
		key: EventKey<T>,
		fn: (T) -> Unit,
	): Subscription = register(key.name, userFn = fn, invoke = wrap(fn), once = false)

	// Raw hatch for dynamic names such as plugin:<id>:<event> — the sanctioned
	// Any? escape, mirroring the web bare-string overload.
	public fun on(
		name: String,
		fn: (Any?) -> Unit,
	): Subscription = register(name, userFn = fn, invoke = fn, once = false)

	public fun <T> once(
		key: EventKey<T>,
		fn: (T) -> Unit,
	): Subscription = register(key.name, userFn = fn, invoke = wrap(fn), once = true)

	// Firehose — called with (name, data) on every emit. It does NOT see the
	// before* dispatch: those listeners are invoked directly so that
	// stopImmediatePropagation can cut the loop, and they never pass through
	// emit(). Anything observing the cancellable seam must subscribe by name.
	public fun onAll(fn: (name: String, data: Any?) -> Unit): Subscription {
		synchronized(listenersLock) {
			if (closed) return Subscription {}
			firehose.add(fn)
		}
		return idempotent { synchronized(listenersLock) { firehose.remove(fn) } }
	}

	public fun <T> off(
		key: EventKey<T>,
		fn: (T) -> Unit,
	) {
		removeByReference(key.name, fn)
	}

	public fun <T> emit(
		key: EventKey<T>,
		data: T,
	) {
		dispatch(key.name, data)
	}

	public fun emit(
		name: String,
		data: Any?,
	) {
		dispatch(name, data)
	}

	public suspend fun <T> dispatchBefore(
		key: EventKey<BeforeEvent<T>>,
		data: T,
		opts: DispatchBeforeOptions,
	): BeforeDispatchResult<T> = dispatchBefore(key, data, opts.timeoutMs)

	// Runs the cancellable before* dispatch for [key] and reports what the
	// caller should do. Kotlin mirror of the web runDispatchBefore.
	//
	// Listeners run in registration order against one shared, mutable
	// BeforeEvent; the first stopImmediatePropagation ends the loop. Any delay
	// gates they registered are then awaited together under [timeoutMs].
	//
	// Order matters and is not arbitrary: the gates are resolved before
	// preventDefault is read, so a listener that both refuses the action and
	// registers a gate still reports the gate's failure. The gate is the more
	// specific answer to why the action did not happen.
	@Suppress("TooGenericExceptionCaught")
	public suspend fun <T> dispatchBefore(
		key: EventKey<BeforeEvent<T>>,
		data: T,
		timeoutMs: Long = DEFAULT_BEFORE_TIMEOUT_MS,
	): BeforeDispatchResult<T> {
		val event: BeforeEvent<T> = BeforeEvent(data)
		pushDispatch(key.name)
		try {
			return runBefore(key.name, event, timeoutMs)
		} finally {
			popDispatch()
		}
	}

	// The body of dispatchBefore, so the stack push above wraps every exit —
	// including the two early returns, which is where a hand-placed pop gets
	// forgotten and leaves the stack claiming a dispatch that finished.
	@Suppress("TooGenericExceptionCaught")
	private suspend fun <T> runBefore(
		name: String,
		event: BeforeEvent<T>,
		timeoutMs: Long,
	): BeforeDispatchResult<T> {
		runListeners(name, event)

		val gateFailure = awaitDelayGates(event.consumeDelays(), timeoutMs)
		if (gateFailure != null) {
			return BeforeDispatchResult(event.data, gateFailure)
		}
		if (event.isDefaultPrevented()) {
			return BeforeDispatchResult(prevented = true, data = event.data, reason = PreventReason.ListenerPrevented)
		}
		return BeforeDispatchResult(prevented = false, data = event.data, reason = null)
	}

	// The same cancellable dispatch, without the gates.
	//
	// beforeMutation is the one before-event the reference dispatches
	// synchronously, and what it guards is the reason: a mutation call site is
	// a plain setter, not a suspending action, and making every one of them
	// suspend in order to ask permission would push that colour onto the whole
	// call chain above it. A listener here can refuse; it cannot hold the door
	// open.
	//
	// A gate registered on one of these is reported rather than dropped. It
	// cannot be honoured — there is nothing to suspend — and a delay that
	// silently did nothing would read as a slow guard that worked.
	@Suppress("TooGenericExceptionCaught")
	public fun <T> dispatchBeforeSync(
		key: EventKey<BeforeEvent<T>>,
		data: T,
	): BeforeDispatchResult<T> {
		val event: BeforeEvent<T> = BeforeEvent(data)
		pushDispatch(key.name)
		try {
			runListeners(key.name, event)

			if (event.consumeDelays().isNotEmpty()) {
				onListenerError?.invoke(
					key.name,
					IllegalStateException("${key.name} is dispatched synchronously and cannot await a delay gate"),
				)
			}

			val prevented: Boolean = event.isDefaultPrevented()
			return BeforeDispatchResult(
				prevented = prevented,
				data = event.data,
				reason = if (prevented) PreventReason.ListenerPrevented else null,
			)
		} finally {
			popDispatch()
		}
	}

	// The listener loop both before-dispatches share.
	//
	// One copy because the two differ only in what they do afterwards, and the
	// loop is where the two rules that are easy to get subtly wrong live:
	// listeners run in registration order against one shared event, and the
	// first stopImmediatePropagation ends it. A listener that throws is
	// reported and the rest still run, because one plugin's bad handler must
	// not silently veto by crashing.
	@Suppress("TooGenericExceptionCaught")
	private fun <T> runListeners(
		name: String,
		event: BeforeEvent<T>,
	) {
		for (listener in listenersOf(name)) {
			if (event.isPropagationStopped()) break
			try {
				listener(event)
			} catch (err: Throwable) {
				onListenerError?.invoke(name, err)
			}
		}
	}

	public fun hasListeners(name: String): Boolean = synchronized(listenersLock) { bus.hasListeners(name) }

	public fun listenerCount(): Int = synchronized(listenersLock) { firehose.size + bus.listenerCount() }

	// Listeners registered before setup move along, so none of them goes quiet.
	internal fun useBus(next: PlayerEventBus) {
		synchronized(listenersLock) {
			if (next === bus) return
			for ((name, list) in listeners) {
				for (listener in list) {
					bus.off(name, listener.invoke)
					next.on(name, listener.invoke)
				}
			}
			bus = next
		}
	}

	// Ordered live invokers for name, already snapshotted. Used by
	// dispatchBefore, which needs to call listeners directly rather than
	// through emit() so stopImmediatePropagation can end the loop. Plugin
	// authors: do not call this — use on(event, fn) to listen.
	internal fun listenersOf(name: String): List<(Any?) -> Unit> = synchronized(listenersLock) { bus.listenersOf(name) }

	// The single place every Subscription is minted. Same userFn reference
	// registered twice is deduplicated by identity, matching the web Set. A
	// repeat registration still gets back a valid handle so dispose() always
	// works, even though no second Listener was created.
	//
	// once removes itself inside the wrapper rather than in the dispatch loop,
	// so both dispatch paths get the behaviour: a before-listener registered
	// with once() must fire once too, and dispatchBefore never sees this flag.
	private fun register(
		name: String,
		userFn: Any,
		invoke: (Any?) -> Unit,
		once: Boolean,
	): Subscription {
		val handle = idempotent { removeByReference(name, userFn) }
		val guarded: (Any?) -> Unit = { data ->
			guard(name) {
				if (once) handle.dispose()
				invoke(data)
			}
		}
		val first =
			synchronized(listenersLock) {
				if (closed) return Subscription {}
				val list = listeners.getOrPut(name) { mutableListOf() }
				if (list.any { it.userFn === userFn }) return handle
				list.add(Listener(userFn, guarded))
				bus.on(name, guarded)
				list.size == 1
			}
		if (first) announceListeners(name, 1.0)
		return handle
	}

	private fun removeByReference(
		name: String,
		userFn: Any,
	) {
		synchronized(listenersLock) {
			val list = listeners[name] ?: return
			list.filter { it.userFn === userFn }.forEach { bus.off(name, it.invoke) }
			list.removeAll { it.userFn === userFn }
			if (list.isNotEmpty()) return
			listeners.remove(name)
		}
		announceListeners(name, 0.0)
	}

	private fun announceListeners(
		name: String,
		count: Double,
	) {
		val key = CoreEvents.ListenersChanged
		if (name == key.name || name == "all") return
		if (hasListeners(key.name)) emit(key, ListenersChangedPayload(name, count))
	}

	internal fun close() {
		synchronized(listenersLock) {
			closed = true
			for ((name, registered) in listeners) {
				for (listener in registered) bus.off(name, listener.invoke)
			}
			listeners.clear()
			firehose.clear()
		}
	}

	public fun dispatching(): List<String> = synchronized(dispatchLock) { dispatchStack.toList() }

	// removeAt(lastIndex) rather than removeLast(), and this is not a style
	// preference. On JVM target 21 Kotlin resolves MutableList.removeLast() to
	// java.util.List.removeLast() from SequencedCollection rather than to its
	// own extension, and that interface method does not exist on every Android
	// device the library supports.
	//
	// It cannot be gated on an API level either. Two phones both reporting API
	// 34 disagreed: the one with an updated ART mainline module had the method
	// and the Android TV box that has never taken a mainline update did not, so
	// every dispatch on it died with NoSuchMethodError. That is 271 of 697
	// tests, and in a shipped build it would be the whole event system.
	private fun dispatch(
		name: String,
		data: Any?,
	) {
		pushDispatch(name)
		try {
			deliver(name, cleanedEvent(data))
		} finally {
			// Guarded, because this stack is not the only writer's.
			//
			// It threw `Index -1 out of bounds` the moment anything in the
			// library launched work from inside a listener: the coroutine runs
			// a dispatch of its own on another thread, the two pushes and pops
			// interleave, and one of them pops a stack the other already
			// emptied. That is a crash in the event bus reached through
			// whatever emitted next — the trace names `subtitle()`, which had
			// nothing to do with it.
			//
			// The stack only backs `dispatching()`, a re-entrancy read for
			// diagnostics, so an interleaved pop costs a wrong name in a
			// debug list. Taking the whole bus down for it is the worse trade.
			popDispatch()
		}
	}

	// One pop for all three dispatch paths.
	//
	// The guard existed at `dispatch` and at neither `dispatchBefore` nor
	// `dispatchBeforeSync`, so the crash it was written to stop still arrived
	// through the other two — `Index -1 out of bounds for length 10`, reached
	// from cycleAudioTrack, which had nothing to do with it. A rule enforced at
	// one of three call sites is not enforced.
	private fun pushDispatch(name: String): Unit = synchronized(dispatchLock) { dispatchStack += name }

	private fun popDispatch(): Unit =
		synchronized(dispatchLock) {
			if (dispatchStack.isNotEmpty()) dispatchStack.removeAt(dispatchStack.lastIndex)
		}

	private fun deliver(
		name: String,
		data: Any?,
	) {
		synchronized(listenersLock) { bus }.emit(name, data)
		for (fn in synchronized(listenersLock) { firehose.toList() }) {
			guard(name) { fn(name, data) }
		}
	}

	// Every registered handler, however it fails, must not stop the remaining
	// ones. Broad Throwable is intentional.
	@Suppress("TooGenericExceptionCaught")
	private inline fun guard(
		name: String,
		call: () -> Unit,
	) {
		try {
			call()
		} catch (err: Throwable) {
			onListenerError?.invoke(name, err)
		}
	}

	public companion object {
		// The web core's cap on how long every delay gate together may hold an
		// action open before it is refused.
		public const val DEFAULT_BEFORE_TIMEOUT_MS: Long = 10_000
	}
}

public data class DispatchBeforeOptions(
	val timeoutMs: Long = EventEmitter.DEFAULT_BEFORE_TIMEOUT_MS,
)
