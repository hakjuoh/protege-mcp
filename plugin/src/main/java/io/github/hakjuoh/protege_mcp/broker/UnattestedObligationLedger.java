package io.github.hakjuoh.protege_mcp.broker;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongPredicate;

/**
 * Tracks revocation obligations for retired backend endpoints that aged out of quarantine before
 * their owning OS process could be proven dead.
 *
 * <p>Bounded at both the endpoint level and the process level: once both bounds are full, one
 * endpoint per process is kept in quarantine ({@code unrecordable = true}) as a live fence target
 * while additional aged-out endpoints of that process are counted against the held record's proof.
 *
 * <p>Not independently thread-safe; callers must hold the owning {@link InstanceRegistry} monitor.
 */
final class UnattestedObligationLedger {

    private final long maxQuarantineMs;
    private final int maxUnattestedWindows;

    /**
     * Endpoints whose retired record was released on age alone, each mapped to the window id a result
     * names it by and the OS pid that owned it. A fence for them can no longer be delivered or disproved,
     * so they are reported unacknowledged from then on rather than vanishing into a clean revocation
     * result. Keyed by the endpoint rather than by that id: one window id can cover several incarnations,
     * and a fanout has to be able to tell the one it holds an acknowledgement for from the one it does
     * not. The pid is what a later broker generation can still ask the OS about, so an obligation handed
     * on in the journal carries it.
     */
    private final Map<InstanceRegistry.EndpointKey, InstanceRegistry.UnattestedEndpoint> unattestedEndpointIds =
            new LinkedHashMap<>();

    /**
     * The processes whose aged-out endpoints this registry could no longer name individually. Past the id
     * bound a window cannot be listed, but the pid that owned it can, and the pid is the whole of what
     * settles such an obligation — so the ones beyond the bound are folded onto their process instead of
     * being left as a tally nothing outside this generation could be told about. One entry stands for
     * however many windows of that process overflowed.
     */
    private final Set<Long> unattestedProcesses = new LinkedHashSet<>();

    /**
     * How many windows of a process were released against a held record's proof, per process. These are the
     * one kind of release that writes nothing down at all — every way of recording an obligation is full,
     * and what stands for the process is an endpoint of it kept in quarantine rather than a note — so they
     * would otherwise be increments nothing could ever take back off {@link #unattestedEndpoints}. The proof
     * that settles them is the same one the held record answers to, that pid being gone, and it has to
     * settle these too: a broker that ever reached this state would answer every revocation asked of it
     * afterwards unconfirmed, for the rest of its life, with nothing anywhere left to fence. Bounded like
     * every other record here; a pid that cannot get an entry leaves its release counted and undischargeable,
     * which over-reports what is unfenced rather than under-reporting it.
     */
    private final Map<Long, Integer> unattestedHeldOverflow = new LinkedHashMap<>();
    private int unattestedEndpoints;

    UnattestedObligationLedger() {
        this(InstanceRegistry.MAX_QUARANTINE_MS, InstanceRegistry.MAX_UNATTESTED_WINDOWS);
    }

    UnattestedObligationLedger(long maxQuarantineMs, int maxUnattestedWindows) {
        this.maxQuarantineMs = maxQuarantineMs;
        this.maxUnattestedWindows = maxUnattestedWindows;
    }

    /**
     * Release retired registrations held longer than {@code maxQuarantineMs}, regardless of what
     * their pid now reports. Returns whether any endpoint went, so the caller can drop the session
     * pins that were waiting for it.
     *
     * <p>Ageing out frees the record, never the obligation: an endpoint that leaves this way was not
     * proven stopped, so its window id is remembered as unattested and every later fanout reports it
     * unacknowledged. That keeps what a revocation claims identical to what it claimed before this
     * bound existed — where the endpoint stayed and its fence POST failed instead — so the bound is
     * about memory, the broker's lifetime and routing, and nothing about attestation.
     *
     * <p>Which is why one endpoint per process does not age out at all: the one whose obligation nothing
     * here can record, because both the window bound and the process bound are full. That record stays in
     * quarantine — a fence target, reported unacknowledged — rather than becoming an obligation only this
     * generation's memory holds. One per process, because that is the grain such an obligation is owed at:
     * the record is settled by its pid being gone, which is equally the proof for every other endpoint of
     * that process, so a second unrecordable window of a process already holding one is released and
     * counted like any overflow onto {@link #unattestedProcesses}. Held records therefore cannot outgrow
     * the machine's live processes, and the ordinary quarantine keeps draining around them.
     */
    boolean expireAgedQuarantine(
            long now,
            Map<String, InstanceRegistry.Process> quarantinedProcesses,
            Map<InstanceRegistry.EndpointKey, InstanceRegistry.QuarantinedWindow> quarantinedWindows) {
        // lastSeenAt / retiredAt are each the last moment that registration was real.
        quarantinedProcesses.values().removeIf(process -> now - process.lastSeenAt > maxQuarantineMs);
        List<InstanceRegistry.EndpointKey> released = new ArrayList<>();
        Map<InstanceRegistry.EndpointKey, InstanceRegistry.QuarantinedWindow> held = new LinkedHashMap<>();
        for (Map.Entry<InstanceRegistry.EndpointKey, InstanceRegistry.QuarantinedWindow> entry
                : quarantinedWindows.entrySet()) {
            InstanceRegistry.QuarantinedWindow endpoint = entry.getValue();
            if (now - endpoint.retiredAt() <= maxQuarantineMs) {
                continue;
            }
            // One endpoint is one obligation, however often it comes back and ages out again: the count
            // and the ids have to describe the same set, or a fanout that recognises an obligation it
            // already fenced would still be left with a window it can never name or account for. Past the
            // id bound a repeat cannot be recognised, so it is counted again - an over-count keeps the
            // revocation unconfirmable, which is the safe direction.
            InstanceRegistry.EndpointKey key = entry.getKey();
            if (unattestedEndpointIds.containsKey(key)) {
                released.add(key);
                continue;
            }
            if (unattestedEndpointIds.size() < maxUnattestedWindows) {
                unattestedEndpointIds.put(key,
                        new InstanceRegistry.UnattestedEndpoint(endpoint.window().id, endpoint.pid()));
            } else if (unattestedProcesses.contains(endpoint.pid())
                    || unattestedProcesses.size() < maxUnattestedWindows) {
                // The window is past the id bound, so nothing can name it - but its process can be named,
                // and a pid is the whole of what settles an obligation for a window that will not come
                // back. Folding the overflow onto the process keeps it something a journal can hand to a
                // successor: an obligation counted here and nowhere else would be lost at the shutdown
                // that ends this generation's memory of it, and a successor would then confirm a fence for
                // an endpoint that may still be serving. One entry covers however many of that process's
                // windows overflow, so a process already recorded absorbs its next window whatever the
                // bound says.
                unattestedProcesses.add(endpoint.pid());
            } else if (holdsUnrecordableEndpointOf(quarantinedWindows, endpoint.pid(), key, held)) {
                // Nothing can record this obligation either, but this process is already owed a fence for
                // an endpoint kept exactly because of that - and that record answers to the same proof
                // this one would: the pid being gone. Keeping a second of them would buy nothing a
                // revocation reads differently and would let held records grow with windows rather than
                // with processes, so this one is released and counted, exactly like an overflow folded
                // onto a process. Counted against that pid, because a count nothing is filed under is a
                // count nothing can settle: this release answers to the same proof the record it defers to
                // does, and has to be given back to the tally when that proof arrives.
                countHeldOverflow(endpoint.pid());
                unattestedEndpoints = saturatingIncrement(unattestedEndpoints);
                released.add(key);
                continue;
            } else {
                // Every way of recording this obligation is full: its window cannot be named, its process
                // cannot be either, and no endpoint of that process is being held for it already.
                // Releasing the record here would be the one outcome that is not allowed - an endpoint
                // that may still be serving forgotten, and a later fence reported confirmed with nothing
                // left to have confirmed it - so the record is kept instead. Kept, it stays exactly what
                // it was before any of these bounds existed: a fence target this broker still sends to and
                // still reports unacknowledged, which is strictly better than any obligation record,
                // because a backend that is still there actually receives the fence. What that costs is
                // retention - the endpoint holds its quarantine slot and this broker stops idle-exiting
                // while it does - and retention is a cost a bound may impose. Forgetting is not.
                held.put(key, new InstanceRegistry.QuarantinedWindow(endpoint.pid(), endpoint.window(),
                        endpoint.retiredAt(), true));
                continue;
            }
            unattestedEndpoints = saturatingIncrement(unattestedEndpoints);
            released.add(key);
        }
        held.forEach(quarantinedWindows::put);
        released.forEach(quarantinedWindows::remove);
        return !released.isEmpty();
    }

    /**
     * Whether this process already has an endpoint held past its retention age because nothing could
     * record the obligation for it — counting the ones marked in the pass now running, so two of a
     * process's windows ageing out together cannot both be kept. The endpoint being examined does not
     * answer for itself: it is the record that would be released, and a record cannot make itself
     * redundant.
     */
    private boolean holdsUnrecordableEndpointOf(
            Map<InstanceRegistry.EndpointKey, InstanceRegistry.QuarantinedWindow> quarantinedWindows,
            long pid,
            InstanceRegistry.EndpointKey examined,
            Map<InstanceRegistry.EndpointKey, InstanceRegistry.QuarantinedWindow> markedThisPass) {
        for (Map.Entry<InstanceRegistry.EndpointKey, InstanceRegistry.QuarantinedWindow> entry
                : quarantinedWindows.entrySet()) {
            InstanceRegistry.QuarantinedWindow endpoint = entry.getValue();
            if (endpoint.pid() == pid && !entry.getKey().equals(examined)
                    && (endpoint.unrecordable() || markedThisPass.containsKey(entry.getKey()))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Count one window released against a held record's proof, under the pid whose record it deferred to.
     * A pid already counted takes its next one whatever the bound says, exactly as a recorded process
     * absorbs its next overflow: the entry is what the proof will be looked up by, not what says how many.
     * Saturates rather than wrapping, and a pid the bound has no room for is simply not counted here — the
     * release is still on the tally, and stays there for the life of this broker.
     */
    private void countHeldOverflow(long pid) {
        Integer counted = unattestedHeldOverflow.get(pid);
        if (counted != null) {
            unattestedHeldOverflow.put(pid, saturatingIncrement(counted));
        } else if (unattestedHeldOverflow.size() < maxUnattestedWindows) {
            unattestedHeldOverflow.put(pid, 1);
        }
    }

    /**
     * Discharge the obligations this registry is owed for processes the OS no longer has, and take them
     * off the tally. Runs on every reap, after the eviction and the expiry, with the same liveness probe
     * and the same cached answers - so an endpoint that ages out in this pass is judged against this
     * pass's reading of its pid rather than the next one's.
     *
     * <p>The proof is the one every other part of this fence accepts, and the one this reap already acts
     * on when it evicts a quarantined endpoint: a pid the kernel has reaped is a process serving nothing,
     * so no window of it is owed a fence any longer. Without this the tally only ever grew, and one wedged
     * instance that aged out and later exited would leave every revocation this broker was asked for
     * afterwards answering unconfirmed with nothing left anywhere to fence - the latch the journal's own
     * discharge exists to avoid, and the same one the eviction order above is written to avoid.
     *
     * <p>A record that stood for a process rather than a window comes off as one, though it may have
     * covered several of that process's windows: how many those were is not recorded per pid, so the tally
     * keeps counting them. That over-reports what is unfenced, which keeps revocations unconfirmed - the
     * safe way to be wrong. The releases counted against a held record's proof are the exception, because
     * how many of those there were is the one thing {@link #unattestedHeldOverflow} does record, so they
     * all come off together. A tally that has saturated is not decremented at all, for the same reason
     * the process record comes off as one: past that point it no longer knows what it is counting.
     */
    void dischargeProvenDeadObligations(Map<Long, Boolean> pidStatus, LongPredicate pidAlive) {
        if (unattestedEndpointIds.isEmpty() && unattestedProcesses.isEmpty()
                && unattestedHeldOverflow.isEmpty()) {
            return;
        }
        long discharged = 0;
        for (Iterator<InstanceRegistry.UnattestedEndpoint> owed = unattestedEndpointIds.values().iterator();
                owed.hasNext();) {
            if (!pidStatus.computeIfAbsent(owed.next().pid(), pidAlive::test)) {
                owed.remove();
                discharged++;
            }
        }
        for (Iterator<Long> owed = unattestedProcesses.iterator(); owed.hasNext();) {
            if (!pidStatus.computeIfAbsent(owed.next(), pidAlive::test)) {
                owed.remove();
                discharged++;
            }
        }
        for (Iterator<Map.Entry<Long, Integer>> owed = unattestedHeldOverflow.entrySet().iterator();
                owed.hasNext();) {
            Map.Entry<Long, Integer> counted = owed.next();
            if (!pidStatus.computeIfAbsent(counted.getKey(), pidAlive::test)) {
                discharged += counted.getValue();
                owed.remove();
            }
        }
        unattestedEndpoints = saturatingDecrement(unattestedEndpoints, discharged);
    }

    /**
     * One more unattested endpoint, or the same count once it can no longer grow. This tally is compared
     * against zero to decide whether a fence obligation is still owed and added to a fanout's window
     * total, and an int that wrapped would read as a negative: an idle broker would compact a live
     * obligation away as "nothing owed", and a revocation would report fewer windows than it fenced.
     * Saturating keeps both readings in the safe direction - still owed, still unconfirmable.
     * Package-private so the arithmetic is testable without ageing out two billion endpoints.
     */
    static int saturatingIncrement(int count) {
        return count == Integer.MAX_VALUE ? count : count + 1;
    }

    /**
     * The same tally with {@code discharged} settled obligations taken off it, in the same safe direction.
     * A saturated tally is left alone: past that point it no longer knows which increments it is made of,
     * so subtracting from it would be arithmetic on a number that has stopped meaning one obligation each.
     * Never below zero either — each discharged record was counted at least once, so a tally that read low
     * would say a lie is possible here that the clamp keeps impossible: fewer owed than are owed.
     */
    static int saturatingDecrement(int count, long discharged) {
        if (discharged <= 0 || count == Integer.MAX_VALUE) return count;
        return (int) Math.max(0, count - discharged);
    }

    List<String> revocationWindowIds() {
        return unattestedEndpointIds.values().stream()
                .map(InstanceRegistry.UnattestedEndpoint::windowId)
                .toList();
    }

    Map<InstanceRegistry.EndpointKey, InstanceRegistry.UnattestedEndpoint> revocationEndpoints() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(unattestedEndpointIds));
    }

    List<InstanceRegistry.UnattestedEndpoint> namedObligations() {
        return List.copyOf(unattestedEndpointIds.values());
    }

    List<Long> processObligations() {
        return List.copyOf(unattestedProcesses);
    }

    int endpointCount() {
        return unattestedEndpoints;
    }
}
