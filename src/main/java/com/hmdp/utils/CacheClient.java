package com.hmdp.utils;

import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.hmdp.entity.Shop;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static com.hmdp.utils.RedisConstants.*;

@Component
public class CacheClient {

    private final StringRedisTemplate stringRedisTemplate;

    public CacheClient(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }


    /**
     *将数据通过key存入redis并设置过期时间
     * @param key Redis键
     * @param value Redis值
     * @param time 过期时间
     * @param unit 过期时间的单位
     */
    public void set(String key, Object value, Long time, TimeUnit unit){
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(value),time,unit);
    }

    /**
     *将数据通过key存入redis并设置过期时间(逻辑过期时间)
     * @param key Redis键
     * @param value Redis值
     * @param time 过期时间
     * @param unit 过期时间的单位
     */
    public void setWithLogicalExpire(String key, Object value, Long time, TimeUnit unit){
        RedisData redisData = new RedisData();
        redisData.setExpireTime(LocalDateTime.now().plusNanos(unit.toNanos(time)));
        redisData.setData(value);
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(redisData));
    }

    /**
     * 解决缓存穿透的查询
     * @param keyPrefix
     * @param id
     * @param type
     * @param dbFallback
     * @param time
     * @param unit
     * @return
     * @param <R>
     * @param <ID>
     */
    public <R,ID> R queryWithPassThrough(String keyPrefix, ID id, Class<R> type, Function<ID,R> dbFallback, Long time, TimeUnit unit){
        String key = keyPrefix + id;
        //先在redis中查找是否有这个店铺
        String JSON = stringRedisTemplate.opsForValue().get(key);
        //找到了则直接返回
        if (StrUtil.isNotBlank(JSON)) {
            return JSONUtil.toBean(JSON, type);
        }
        //如果不等于null，说明命中了空字符串，返回不存在这个商铺(防止缓存穿透)
        if(JSON != null){
            return null;
        }
        //没有则在数据库中查找
        R r = dbFallback.apply(id);
        //没查到返回fail
        if (r==null) {
            set(keyPrefix+id,"",CACHE_NULL_TTL,TimeUnit.MINUTES);
            return null;
        }
        //查到了放到redis当中
        set(keyPrefix+id,r,time,unit);
        return r;
    }

    /**
     * 解决缓存穿透和击穿的查询(互斥锁)
     * @param keyPrefix
     * @param id
     * @param type
     * @param lockKeyPrefix
     * @param time
     * @param unit
     * @param dbFallback
     * @return
     * @param <R>
     * @param <ID>
     */
    public <R,ID> R queryWithMutex(String keyPrefix, ID id,Class<R> type,String lockKeyPrefix, Long time, TimeUnit unit, Function<ID,R> dbFallback){
        String key = keyPrefix + id;
        //先在redis中查找是否有这个店铺
        String JSON = stringRedisTemplate.opsForValue().get(key);
        //找到了则直接返回
        if (StrUtil.isNotBlank(JSON)) {
            return JSONUtil.toBean(JSON, type);
        }
        //如果不等于null，说明命中了空字符串，返回不存在这个商铺(防止缓存穿透)
        if(JSON != null){
            return null;
        }
        //缓存层没找到,要加锁查询数据库
        //TODO 从在redis中读完数据到抢锁这中间这一部分时间，可能别的线程已经把redis写好了，但是我们读的是空的
        String lockKey = lockKeyPrefix + id;
        boolean islock = false;
        try {
            //上锁
            islock = tryLock(lockKey);
            if(!islock){
                Thread.sleep(200);
                //递归调用，从redis中再查一次
                return queryWithMutex(keyPrefix, id, type, lockKeyPrefix, time, unit,dbFallback);
            }
            //抢到锁了，二次校验一下
            JSON = stringRedisTemplate.opsForValue().get(key);
            //找到了则直接返回
            if (StrUtil.isNotBlank(JSON)) {
                return JSONUtil.toBean(JSON, type);
            }
            //如果不等于null，说明命中了空字符串，返回不存在这个商铺(防止缓存穿透)
            if(JSON != null){
                return null;
            }
            //抢到锁了,则在数据库中查找
            R r = dbFallback.apply(id);
            //没查到返回fail
            if (r==null) {
                set(keyPrefix + id,"",CACHE_NULL_TTL,TimeUnit.MINUTES);
                return null;
            }
            //查到了放到redis当中
            set(keyPrefix + id, r, time, unit);
            return r;
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        } finally {
            //只有抢到锁的线程才能释放锁
            if(islock){
                unlock(lockKey);
            }
        }
    }
    private boolean tryLock(String key){
        Boolean flag = stringRedisTemplate.opsForValue().setIfAbsent(key,"1",LOCK_SHOP_TTL,TimeUnit.SECONDS);
        return BooleanUtil.isTrue(flag);
    }

    private void unlock(String key){
        stringRedisTemplate.delete(key);
    }
}
