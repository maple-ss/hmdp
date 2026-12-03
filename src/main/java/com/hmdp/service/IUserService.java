package com.hmdp.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.hmdp.dto.LoginFormDTO;
import com.hmdp.dto.Result;
import com.hmdp.entity.User;

import javax.servlet.http.HttpSession;

/**
 * <p>
 *  服务类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */

/**
 * 继承IService<User>的原因是IService<User>内部有一系列的方法，如果不继承的话，
 * 虽然UserServiceImpl继承了ServiceImpl<UserMapper, User>当中的一系列增删改查方法
 * 但是我们把UserServiceImpl注入后去使用这些方法会报错，因为这些方法并没有被声明，所以
 * 继承IService<User>的原因是声明这些方法
 */
public interface IUserService extends IService<User> {


    Result sendCode(String phone, HttpSession session);

    Result login(LoginFormDTO loginForm, HttpSession session);

    // TODO [P0-3] 注销时需要删除 Redis 中的登录 token。
    Result logout(String token);
}
