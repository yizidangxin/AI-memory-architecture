package core.auth;

import core.model.MemoryItem;
import java.util.Set;

/** Server-owned visibility rules; the core does not infer scene or privacy access. */
public interface VisibilityPolicy {
    boolean canSee(Identity viewer, MemoryItem record);
    Set<String> visibleFields(Identity viewer, Identity target);
}
