package com.team23.trojanrideshare.domain;

import java.time.Instant;

/**
 * A student waiting for a seat on a Full ride. Entries are kept in the order students joined,
 * and the first one gets a pending join request when a seat opens.
 */
public class WaitlistEntry {

    private String userId;
    private String displayName;
    private Instant joinedAt;

    public WaitlistEntry() {
    }

    public WaitlistEntry(String userId, String displayName, Instant joinedAt) {
        this.userId = userId;
        this.displayName = displayName;
        this.joinedAt = joinedAt;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public Instant getJoinedAt() {
        return joinedAt;
    }

    public void setJoinedAt(Instant joinedAt) {
        this.joinedAt = joinedAt;
    }

    public WaitlistEntry copy() {
        return new WaitlistEntry(userId, displayName, joinedAt);
    }
}
