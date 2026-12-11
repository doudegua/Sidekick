package net.doudegua.utils;

/**
 * 全项目共用的常量。
 * <p>
 * 参考项目里这个类混着业务键（帖子、抢课、视频），搬过来时只留下
 * 认证/限流/邮件验证码这几组真正通用的。agent 链路自己的队列名、Redis 键
 * 等写起来时再单独放一个类，别让这个文件又变成大杂烩。
 */
public class Const {

    /** JWT 黑名单（登出用），键形如 {@code jwt:blacklist:<jti>}。 */
    public static final String JWT_BLACK_LIST = "jwt:blacklist:";

    public static final int ORDER_CORS = -102;
    public static final int ORDER_LIMIT = -101;

    /** 同一 IP 发送邮箱验证码的频率锁。 */
    public static final String VERIFY_EMAIL_LIMIT = "verify:email:limit:";
    /** 邮箱验证码本身，3 分钟过期。 */
    public static final String VERIFY_EMAIL_DATA = "verify:email:data:";

    public static final String FLOW_LIMIT_COUNTER = "flow:counter:";
    public static final String FLOW_LIMIT_BLOCK = "flow:block:";
    /** 图片的秒级计数器。和 API 的分开，这样"页面挂了几张图"不会挤占 API 的额度 */
    public static final String FLOW_IMAGE_SECOND = "flow:image:second:";
    /** 图片日流量累计（字节）。键里带日期，跨天自然就是新键 */
    public static final String FLOW_IMAGE_BYTES = "flow:image:bytes:";

    /**
     * 当前登录用户 id 在 request attribute 里的键名。
     * <p>
     * 必须和 JwtAuthorizeFilter 里 setAttribute 用的名字一致，否则读的人永远拿到 null。
     * 参考项目踩过这个坑：这里写 "userId"、过滤器写 "id"，日志里的身份那一栏一直是"未验证"。
     */
    public final static String ATTR_USER_ID = "id";
}
