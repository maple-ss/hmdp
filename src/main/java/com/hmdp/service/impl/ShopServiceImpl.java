package com.hmdp.service.impl;

import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.service.IShopService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisData;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;

import java.time.LocalDateTime;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.hmdp.utils.RedisConstants.*;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class ShopServiceImpl extends ServiceImpl<ShopMapper, Shop> implements IShopService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public Result queryShopById(Long id) {

        //缓存穿透(如果数据库也没查到就给redis建一个空的缓存)
        //  Shop shop=queryWithPassThrough(id);
        //解决缓存穿透与版本缓存击穿(通过互斥锁解决)
        Shop shop = queryWithMutex(id);
        //逻辑过期解决缓存击穿
        if(shop == null){
            return Result.fail("店铺不存在");
        }
        //返回结果
        return Result.ok(shop);

    }
//    只解决缓存穿透
//    public Shop queryWithPassThrough(Long id){
//        String key = CACHE_SHOP_KEY + id;
//        //先在redis中查找是否有这个店铺
//        String shopJSON = stringRedisTemplate.opsForValue().get(key);
//        //找到了则直接返回
//        if (StrUtil.isNotBlank(shopJSON)) {
//            Shop shop = JSONUtil.toBean(shopJSON, Shop.class);
//            return shop;
//        }
//        //如果不等于null，说明命中了空字符串，返回不存在这个商铺(防止缓存穿透)
//        if(shopJSON != null){
//            return null;
//        }
//        //没有则在数据库中查找
//        Shop shop = getById(id);
//        //没查到返回fail
//        if (shop==null) {
//            stringRedisTemplate.opsForValue().set(key,"",CACHE_NULL_TTL, TimeUnit.MINUTES);
//            return null;
//        }
//        //查到了放到redis当中
//        stringRedisTemplate.opsForValue().set(key,JSONUtil.toJsonStr(shop),CACHE_SHOP_TTL, TimeUnit.MINUTES);
//        return shop;
//    }

    //根据id查询店铺，解决缓存击穿和穿透版本(互斥锁版本)
    public Shop queryWithMutex(Long id){
        String key = CACHE_SHOP_KEY + id;
        //先在redis中查找是否有这个店铺
        String shopJSON = stringRedisTemplate.opsForValue().get(key);
        //找到了则直接返回
        if (StrUtil.isNotBlank(shopJSON)) {
            Shop shop = JSONUtil.toBean(shopJSON, Shop.class);
            return shop;
        }
        //如果不等于null，说明命中了空字符串，返回不存在这个商铺(防止缓存穿透)
        if(shopJSON != null){
            return null;
        }
        //缓存层没找到,要加锁查询数据库

        //TODO 从在redis中读完数据到抢锁这中间这一部分时间，可能别的线程已经把redis写好了，但是我们读的是空的
        String lockKey = "lock:shop:" + id;
        boolean islock = false;
        try {
            //上锁
            islock = tryLock(lockKey);
            if(!islock){
                Thread.sleep(200);
                //递归调用，从redis中再查一次
                return queryWithMutex(id);
            }
            //抢到锁了，二次校验一下
            shopJSON = stringRedisTemplate.opsForValue().get(key);
            //找到了则直接返回
            if (StrUtil.isNotBlank(shopJSON)) {
                Shop shop = JSONUtil.toBean(shopJSON, Shop.class);
                return shop;
            }
            //如果不等于null，说明命中了空字符串，返回不存在这个商铺(防止缓存穿透)
            if(shopJSON != null){
                return null;
            }
            //抢到锁了,则在数据库中查找
            Shop shop = getById(id);
            //没查到返回fail
            if (shop==null) {
                stringRedisTemplate.opsForValue().set(key,"",CACHE_NULL_TTL, TimeUnit.MINUTES);
                return null;
            }
            //查到了放到redis当中
            stringRedisTemplate.opsForValue().set(key,JSONUtil.toJsonStr(shop),CACHE_SHOP_TTL, TimeUnit.MINUTES);
            return shop;
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        } finally {
            //只有抢到锁的线程才能释放锁
            if(islock){
                unlock(lockKey);
            }
        }
    }


    //建立一个线程池，有十个线程
    private static final ExecutorService CACHE_REBUILD_EXECUTOR = Executors.newFixedThreadPool(10);

    /**
     * 使用逻辑过期来解决缓存击穿
     * @param id
     * @return
     */
    public Shop queryWithLogicalExpire(Long id){
        String key = CACHE_SHOP_KEY + id;
        //先在redis中查找是否有这个店铺
        String shopJSON = stringRedisTemplate.opsForValue().get(key);
        /**没找到或者找到空的直接返回
         * (这里有个疑点，我怀疑管理端在插入店铺的时候需要把数据缓存进去，
         * 而不是像互斥锁那种等用户查的时候再自己查数据库,因为这个方法没有查数据库的功能
         * 所以我觉得redis中一定要有数据，没有数据的就是不存在的店铺)
         */
        if (StrUtil.isBlank(shopJSON)) {
            return null;
        }
        //找到对应id商铺的数据
        RedisData redisData = JSONUtil.toBean(shopJSON, RedisData.class);
        Shop shop = JSONUtil.toBean((JSONObject) redisData.getData(), Shop.class);
        //拿到商铺数据的逻辑过期时间
        LocalDateTime expireTime = redisData.getExpireTime();
        //判断是否过期
        if(expireTime.isAfter(LocalDateTime.now())){
            //expireTime在当前时间之后，代表没有过期
            return shop;
        }
        //过期了则试图拿到互斥锁
        boolean isLock = tryLock(LOCK_SHOP_KEY + id);
        //拿到了互斥锁交给另一个线程去更新数据你，自己返回旧数据
        if(isLock){
            //抢到锁了第一件事是二次校验
            shopJSON = stringRedisTemplate.opsForValue().get(key);
            if (StrUtil.isBlank(shopJSON)) {
                unlock(LOCK_SHOP_KEY+shop.getId());
                return null;
            }
            redisData = JSONUtil.toBean(shopJSON, RedisData.class);
            shop = JSONUtil.toBean((JSONObject) redisData.getData(), Shop.class);
            //拿到商铺数据的逻辑过期时间
            expireTime = redisData.getExpireTime();
            //判断是否过期
            if(expireTime.isAfter(LocalDateTime.now())){
                //expireTime在当前时间之后，代表没有过期
                //重新校验发现已经更新了，主动释放锁并返回
                unlock(LOCK_SHOP_KEY+shop.getId());
                return shop;
            }
            //给另一个线程去更新数据
            CACHE_REBUILD_EXECUTOR.submit(()->{
                try {
                    this.saveShop2Redis(id,20L);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    unlock(LOCK_SHOP_KEY + id);
                }
            });

        }
        /**
         * 因为这里是到了过期时间才去用别的线程拿到数据库里的数据来更新redis
         * 所以就算管理端更新了数据，也不会立刻更新数据
         */
        //没拿到直接返回旧数据
        return shop;
    }

    @Override
    @Transactional
    public Result update(Shop shop) {
        if(shop.getId() == null){
            return Result.fail("店铺不能为空");
        }
        //更新数据库
        updateById(shop);
        //删除缓存
        stringRedisTemplate.delete(CACHE_SHOP_KEY + shop.getId());
        return Result.ok();
    }

    private boolean tryLock(String key){
        Boolean flag = stringRedisTemplate.opsForValue().setIfAbsent(key,"1",LOCK_SHOP_TTL,TimeUnit.SECONDS);
        return BooleanUtil.isTrue(flag);
    }

    private void unlock(String key){
        stringRedisTemplate.delete(key);
    }

    /**
     * 从数据库中读取对应id的shop,并设置逻辑过期时间更新到redis
     * @param id
     * @param expireSeconds
     */
    public void saveShop2Redis(Long id,Long expireSeconds){
        //根据id查询数据库
        Shop shop = getById(id);
        //封装逻辑过期时间
        RedisData redisData = new RedisData();
        redisData.setData(shop);
        redisData.setExpireTime(LocalDateTime.now().plusSeconds(expireSeconds));
        //更新Redis
        stringRedisTemplate.opsForValue().set(CACHE_SHOP_KEY + id,JSONUtil.toJsonStr(redisData));

    }
}
