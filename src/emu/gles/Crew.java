package emu.gles;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.IntConsumer;

/** Threads that share out many short jobs. They stay awake for a moment after each job, because the next one comes soon. */
final class Crew {
    private static final long AWAKE = 300_000;
    private record Job(IntConsumer work, int parts, AtomicInteger next, AtomicInteger done) {
        void help() { int i; while ((i = next.getAndIncrement()) < parts) try { work.accept(i); } finally { done.incrementAndGet(); } }
    }
    private final Thread[] threads; private volatile Job job; private volatile Throwable failed;
    private final AtomicInteger asleep = new AtomicInteger();

    Crew(int n) { threads = new Thread[n]; for (int i = 0; i < n; i++) { threads[i] = new Thread(this::live, "3d-draw-" + i); threads[i].setDaemon(true); threads[i].start(); } }
    int size() { return threads.length + 1; }

    private void live() {
        Job last = null; long since = System.nanoTime();
        while (true) {
            Job j = job; if (j != last) { last = j; try { j.help(); } catch (Throwable t) { failed = t; } since = System.nanoTime(); continue; }
            if (System.nanoTime() - since < AWAKE) { Thread.onSpinWait(); continue; }
            asleep.incrementAndGet(); if (job == last) LockSupport.parkNanos(this, 50_000_000); asleep.decrementAndGet();
        }
    }

    /** does work for 0 to parts - 1 and comes back when all of it is done */
    void run(int parts, IntConsumer work) {
        if (parts <= 1) { if (parts == 1) work.accept(0); return; } Job j = new Job(work, parts, new AtomicInteger(), new AtomicInteger()); job = j; if (asleep.get() > 0) for (Thread t : threads) LockSupport.unpark(t);
        j.help(); while (j.done.get() < parts) Thread.onSpinWait(); Throwable t = failed; if (t != null) { failed = null; throw new IllegalStateException("drawing", t); }
    }
}
