package com.eddyizm.tempus.util;

import java.util.concurrent.CopyOnWriteArrayList;

/** Tiny main-thread broadcast of the current playback position, for views that draw progress (e.g. CompassRingView). */
public final class PlaybackProgress {
    public interface Listener { void onProgress(long positionMs, long durationMs); }

    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static long position, duration;

    private PlaybackProgress() {}

    public static void publishPosition(long positionMs) { position = Math.max(0, positionMs); notifyListeners(); }
    public static void publishDuration(long durationMs) { duration = Math.max(0, durationMs); notifyListeners(); }
    public static void addListener(Listener l) { LISTENERS.addIfAbsent(l); l.onProgress(position, duration); }
    public static void removeListener(Listener l) { LISTENERS.remove(l); }

    private static void notifyListeners() { for (Listener l : LISTENERS) l.onProgress(position, duration); }
}
