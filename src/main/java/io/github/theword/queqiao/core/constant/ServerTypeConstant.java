package io.github.theword.queqiao.core.constant;

/**
 * 服务端类型常量
 *
 * <p>插件/模组 初始化阶段使用
 */
public class ServerTypeConstant {

    public static final String ORIGIN = "origin";

    public static final String SPIGOT = "spigot";
    public static final String PAPER = "paper";

    public static final String BUNGEE = "bungee";
    public static final String VELOCITY = "velocity";

    public static final String FORGE = "forge";
    public static final String FABRIC = "fabric";
    public static final String NEOFORGE = "neoforge";

    /**
     * 判断默认数据目录是否使用 config/；例外平台可覆盖 getDataDirectory。
     *
     * @param type 平台类型，取值应来自本类的常量
     * @return 是否为模组服务端类型
     */
    public static boolean isModType(String type) {
        return FORGE.equals(type) || FABRIC.equals(type) || NEOFORGE.equals(type);
    }
}
