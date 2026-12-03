package core.auth;

import core.model.MemoryItem;

/** Server-owned authorization for NPC-to-NPC relay. */
@FunctionalInterface
public interface RelayPolicy { boolean canRelay(Identity speaker, Identity recipient, MemoryItem record); }
