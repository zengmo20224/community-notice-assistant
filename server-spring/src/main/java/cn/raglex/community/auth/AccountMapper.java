package cn.raglex.community.auth;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
interface AccountMapper extends BaseMapper<Account> {}

@TableName("users")
class Account {
    @TableId(type = IdType.AUTO)
    Long id;
    String username;
    String email;
    String passwordHash;
    String realName;
    String role;
    Boolean isActive;
    String createdAt;
    String updatedAt;
}

