package com.sylmel.inventory;

public enum CommitOutcome {
    COMMITTED,
    EXPIRED_ON_TOUCH,
    ALREADY_EXPIRED,
    ALREADY_RELEASED,
    ALREADY_COMMITTED
}
