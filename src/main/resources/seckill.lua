local voucherId = ARGV[1]
local userId = ARGV[2]
local orderId = ARGV[3]

local stockKey = KEYS[1]
local orderKey = KEYS[2]
local streamKey = KEYS[3]

local stock = tonumber(redis.call('get', stockKey))
if stock == nil or stock <= 0 then
    return 1
end

if redis.call('sismember', orderKey, userId) == 1 then
    return 2
end

redis.call('incrby', stockKey, -1)
redis.call('sadd', orderKey, userId)
redis.call(
        'xadd',
        streamKey,
        '*',
        'orderId',
        orderId,
        'userId',
        userId,
        'voucherId',
        voucherId
)
return 0
