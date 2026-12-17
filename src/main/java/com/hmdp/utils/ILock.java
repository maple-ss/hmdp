package com.hmdp.utils;

public interface ILock {

    /**
     * 尝试获取锁
     * @param timeOutSec 锁的过期时间
     * @return 返回true表示成功获取锁，false则表示没获取到锁
     */
    boolean tryLock(Long timeOutSec);

    /**
     * 释放锁
     */
    void unLock();
}
