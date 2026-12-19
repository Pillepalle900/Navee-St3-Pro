package de.scooter.stunlock.firmware;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import de.scooter.stunlock.firmware.patches.ControllerBoostUnlockPatch;
import de.scooter.stunlock.firmware.patches.DashboardMenuUnlockPatch;

/** Every patch this app knows about, for any firmware kind. */
public final class PatchCatalog {

    private static final List<Patch> ALL = Collections.unmodifiableList(new ArrayList<Patch>() {{
        add(new ControllerBoostUnlockPatch());
        add(new DashboardMenuUnlockPatch());
    }});

    private PatchCatalog() {
    }

    public static List<Patch> all() {
        return ALL;
    }

    /** Patches registered for the given firmware kind, in catalog order. */
    public static List<Patch> forKind(FirmwareContainer.Kind kind) {
        List<Patch> out = new ArrayList<>();
        for (Patch p : ALL) {
            if (p.targetKind() == kind) out.add(p);
        }
        return out;
    }
}
