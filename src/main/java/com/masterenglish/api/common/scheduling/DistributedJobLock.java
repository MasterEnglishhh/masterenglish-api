package com.masterenglish.api.common.scheduling;

/**
 * Coordinates scheduled background jobs across multiple API replicas so at most one instance
 * executes a given job run at a time.
 */
public interface DistributedJobLock {
    boolean runIfAcquired(String lockName, Runnable task);
}
