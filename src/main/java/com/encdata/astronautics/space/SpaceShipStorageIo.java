package com.encdata.astronautics.space;

import java.util.concurrent.locks.ReentrantReadWriteLock;

public final class SpaceShipStorageIo {
    private static final ReentrantReadWriteLock LOCK = new ReentrantReadWriteLock(true);

    private SpaceShipStorageIo() {}

    public static void lockRead() {
        LOCK.readLock().lock();
    }

    public static void unlockRead() {
        LOCK.readLock().unlock();
    }

    public static void lockWrite() {
        LOCK.writeLock().lock();
    }

    public static void unlockWrite() {
        LOCK.writeLock().unlock();
    }
}
