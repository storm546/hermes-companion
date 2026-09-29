package cloud.stormlabs.hermescompanion;

/** Pure place transition and command cooldown decision. */
final class PresenceDecision {
    static final long COOLDOWN_MS = 10 * 60 * 1000L;

    static boolean shouldRun(boolean inside, int lastState, long lastRun, long now) {
        return lastState != -1 && lastState != (inside ? 1 : 0)
                && (lastRun <= 0 || now < lastRun || now - lastRun >= COOLDOWN_MS);
    }
}
