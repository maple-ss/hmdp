package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.LoginFormDTO;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.User;
import com.hmdp.mapper.UserMapper;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RegexUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import javax.servlet.http.HttpSession;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.hmdp.utils.RedisConstants.*;
import static com.hmdp.utils.SystemConstants.USER_NICK_NAME_PREFIX;

/**
 * User service implementation.
 */
@Service
@Slf4j
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements IUserService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    // TODO [P0-4] 使用 Lua 原子校验并删除验证码，防止并发请求重复使用同一个验证码。
    private static final DefaultRedisScript<Long> VERIFY_CODE_SCRIPT = new DefaultRedisScript<>(
            "local value = redis.call('get', KEYS[1]); " +
                    "if value == ARGV[1] then redis.call('del', KEYS[1]); return 1; end; " +
                    "return 0;",
            Long.class
    );

    @Override
    public Result sendCode(String phone, HttpSession session) {
        if (RegexUtils.isPhoneInvalid(phone)) {
            return Result.fail("手机号格式错误");
        }
        // TODO [P0-5] 同一手机号在冷却时间内只允许发送一次验证码。
        String sendLimitKey = LOGIN_CODE_SEND_LIMIT_KEY + phone;
        Boolean canSend = stringRedisTemplate.opsForValue().setIfAbsent(
                sendLimitKey,
                "1",
                LOGIN_CODE_SEND_LIMIT_TTL,
                TimeUnit.SECONDS
        );
        if (!Boolean.TRUE.equals(canSend)) {
            return Result.fail("验证码发送过于频繁，请稍后再试");
        }

        String code = RandomUtil.randomNumbers(6);
        stringRedisTemplate.opsForValue().set(
                LOGIN_CODE_KEY + phone,
                code,
                LOGIN_CODE_TTL,
                TimeUnit.MINUTES
        );

        log.info("Verification code: {}", code);
        return Result.ok();
    }

    @Override
    public Result login(LoginFormDTO loginForm, HttpSession session) {
        if (RegexUtils.isPhoneInvalid(loginForm.getPhone())) {
            return Result.fail("手机号格式错误");
        }

        // TODO [P0-5] 同一手机号错误次数过多后禁止继续校验验证码。
        String codeKey = LOGIN_CODE_KEY + loginForm.getPhone();
        String failKey = LOGIN_CODE_FAIL_KEY + loginForm.getPhone();
        String failCountValue = stringRedisTemplate.opsForValue().get(failKey);
        if (failCountValue != null
                && Long.parseLong(failCountValue) >= LOGIN_CODE_MAX_FAIL_COUNT) {
            return Result.fail("验证码错误次数过多，请稍后再试");
        }

        // TODO [P0-5] 格式不正确的验证码也计入登录失败次数。
        if (RegexUtils.isCodeInvalid(loginForm.getCode())) {
            recordLoginFailure(failKey);
            return Result.fail("验证码错误");
        }

        // TODO [P0-4] 通过一次 Redis 操作校验并消费验证码。
        Long verified = stringRedisTemplate.execute(
                VERIFY_CODE_SCRIPT,
                Collections.singletonList(codeKey),
                loginForm.getCode()
        );
        if (!Long.valueOf(1L).equals(verified)) {
            // TODO [P0-5] 每次验证码错误都记录次数，并在第一次失败时设置固定窗口。
            recordLoginFailure(failKey);
            return Result.fail("验证码错误");
        }

        // TODO [P0-5] 验证成功后清除失败次数。
        stringRedisTemplate.delete(failKey);

        User user = lambdaQuery().eq(User::getPhone, loginForm.getPhone()).one();
        if (user == null) {
            user = createUserWithPhone(loginForm.getPhone());
            save(user);
        }

        String token = UUID.randomUUID().toString();
        UserDTO userDTO = BeanUtil.copyProperties(user, UserDTO.class);

        // TODO [P0-2] 使用 StringRedisTemplate 写入前，将所有 Hash value 转为字符串。
        Map<String, Object> userMap = BeanUtil.beanToMap(
                userDTO,
                new HashMap<>(),
                CopyOptions.create()
                        .setIgnoreNullValue(true)//忽略所有为null的值
                        .setFieldValueEditor((fieldName, fieldValue) -> fieldValue.toString())//把每一个字段的value变成string类型
        );
        //每次登录生成的toke都是不一样的，时效是120分钟
        String tokenKey = LOGIN_USER_KEY + token;
        stringRedisTemplate.opsForHash().putAll(tokenKey, userMap);
        stringRedisTemplate.expire(tokenKey, 120, TimeUnit.MINUTES);
        //登录成功了会返回一个类似这种的东西
        /**
         * {
         *   "success": true,
         *   "data": "8a72c8f2-8bd4-4dc1-b0b5-51e6a1d324e5"
         * }
         * 其中我们放进去的token就是这里的data
         * 每次登录生成的toke都是不一样的，时效是120分钟
         */
        return Result.ok(token);
    }

    @Override
    public Result logout(String token) {
        // TODO [P0-3] 注销时删除 Redis 中的 token，而不是只让 HttpSession 失效。
        if (StrUtil.isNotBlank(token)) {
            stringRedisTemplate.delete(LOGIN_USER_KEY + token);
        }
        return Result.ok();
    }

    // TODO [P0-5] 递增失败次数，并仅在第一次失败时设置固定 TTL。
    private void recordLoginFailure(String failKey) {
        Long failCount = stringRedisTemplate.opsForValue().increment(failKey);
        if (failCount != null && failCount == 1L) {
            stringRedisTemplate.expire(failKey, LOGIN_CODE_FAIL_TTL, TimeUnit.MINUTES);
        }
    }

    private User createUserWithPhone(String phone) {
        User user = new User();
        user.setPhone(phone);
        user.setNickName(USER_NICK_NAME_PREFIX + RandomUtil.randomString(10));
        return user;
    }
}
