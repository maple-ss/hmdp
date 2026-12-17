package com.hmdp.utils;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public class SimpleRedisLock implements ILock{

    private StringRedisTemplate stringRedisTemplate;

    private String name;

    public SimpleRedisLock(StringRedisTemplate stringRedisTemplate, String name) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.name = name;
    }

    private static final String KEY_PREFIX = "lock";

    private static final String ID_PREFIX = UUID.randomUUID().toString() + "-";

    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT =
            new DefaultRedisScript<>(
                    "if redis.call('get', KEYS[1]) == ARGV[1] then " +
                    "return redis.call('del', KEYS[1]) " +
                    "else return 0 end",
                    Long.class
            );

    @Override
    public boolean tryLock(Long timeOutSec) {
        //拿到当前线程id来代表value值
        /**
         * 因为多个服务器的话，他们的线程id是递增的，那么可能存在两台服务器的线程id是相同的
         * 所以给他加上一个前缀随机数即可作为不同锁的唯一标识
        **/
        String threadId = ID_PREFIX + Thread.currentThread().getId();
        Boolean success = stringRedisTemplate.opsForValue()
                .setIfAbsent(KEY_PREFIX + name, threadId + "", timeOutSec, TimeUnit.SECONDS);
        //success是Boolean类型(是包装类)，而返回值是boolean类型，存在一个拆箱的过程，如果success是null那么拆箱会返回空指针异常
        return Boolean.TRUE.equals(success);
    }

    @Override
    public void unLock() {

        //获取当前锁的value值，来判断当前要解的锁是不是自己的锁
        String threadId = ID_PREFIX + Thread.currentThread().getId();
        stringRedisTemplate.execute(
                UNLOCK_SCRIPT,
                Collections.singletonList(KEY_PREFIX + name),
                threadId
        );

    }
}
