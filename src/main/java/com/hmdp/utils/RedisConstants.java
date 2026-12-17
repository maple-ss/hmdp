package com.hmdp.utils;

public class RedisConstants {
    public static final String CACHE_SHOP_TYPE_KEY = "cache:shopType:";
    public static final String LOGIN_CODE_KEY = "login:code:";
    public static final Long LOGIN_CODE_TTL = 2L;
    // TODO [P0-5] 增加验证码发送冷却和登录失败次数限制。
    public static final String LOGIN_CODE_SEND_LIMIT_KEY = "login:code:send:";
    public static final Long LOGIN_CODE_SEND_LIMIT_TTL = 60L;
    public static final String LOGIN_CODE_FAIL_KEY = "login:code:fail:";
    public static final Long LOGIN_CODE_MAX_FAIL_COUNT = 5L;
    public static final Long LOGIN_CODE_FAIL_TTL = 10L;
    public static final String LOGIN_USER_KEY = "login:token:";
    public static final Long LOGIN_USER_TTL = 36000L;

    public static final Long CACHE_NULL_TTL = 2L;

    public static final Long CACHE_SHOP_TTL = 30L;
    public static final String CACHE_SHOP_KEY = "cache:shop:";

    public static final String LOCK_SHOP_KEY = "lock:shop:";
    public static final Long LOCK_SHOP_TTL = 10L;

    public static final String SECKILL_STOCK_KEY = "seckill:stock:";
    public static final String SECKILL_ORDER_KEY = "seckill:order:";
    public static final String SECKILL_STREAM_KEY = "stream.orders";
    public static final String SECKILL_STREAM_GROUP = "g1";
    public static final String SECKILL_STREAM_DLQ_KEY = "stream.orders.dlq";
    public static final String BLOG_LIKED_KEY = "blog:liked:";
    public static final String FEED_KEY = "feed:";
    public static final String SHOP_GEO_KEY = "shop:geo:";
    public static final String USER_SIGN_KEY = "sign:";
}
