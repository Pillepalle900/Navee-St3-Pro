package de.scooter.stunlock.firmware;

/**
 * A single, independently verifiable firmware patch.
 *
 * Every patch here works by locating an exact byte signature first (not a
 * blind fixed offset) and refuses to apply if the signature does not match
 * byte-for-byte. That is the same safety principle the original Navee
 * Flasher's native patch scanner uses ("no verified ... sites" / "... since
 * scan" bail-out messages found in its libnvxfw.so): never touch a firmware
 * image unless the exact bytes we expect are actually there.
 */
public interface Patch {

    String id();

    String title();

    /** Plain-language explanation of exactly what this patch changes and why. */
    String description();

    FirmwareContainer.Kind targetKind();

    /**
     * Returns true if the exact, verified byte signature this patch depends
     * on is present (and not already patched) in {@code data}.
     */
    boolean isAvailable(byte[] data);

    /** Returns true if the signature is present AND already in patched form. */
    boolean isAlreadyApplied(byte[] data);

    /**
     * Applies the patch in place. Must throw IllegalStateException if
     * {@link #isAvailable} would return false - callers must check first,
     * this is a defensive double-check, not the primary guard.
     */
    void apply(byte[] data);
}
