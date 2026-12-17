package com.family.finance.auth;

import org.springframework.stereotype.Component;

import java.util.concurrent.locks.ReentrantReadWriteLock;

@Component
public class LedgerWriteGate {
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock(true);

    public void lock() { lock.writeLock().lock(); }
    public void unlock() { lock.writeLock().unlock(); }
    public void readLock() { lock.readLock().lock(); }
    public void readUnlock() { lock.readLock().unlock(); }
}
