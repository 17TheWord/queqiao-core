package io.github.theword.queqiao.core.rcon;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.exception.rcon.RconException;
import org.glavo.rcon.AuthenticationException;
import org.glavo.rcon.Rcon;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 单条 RCON 连接的生命周期与命令串行化。lifecycleLock 保护状态及引用，commandLock 串行命令。stop 不获取 commandLock，以免等待阻塞命令；
 * 停止为终态，迟到连接不发布。
 */
public class RconClient {

    /** TCP 连接超时及 Socket 单次读等待超时；这是空闲超时，不是整个命令的总耗时上限。 */
    static final int SOCKET_TIMEOUT_MILLIS = 10_000;

    /** 默认 IPv4 回环地址，避免 localhost 优先解析为 IPv6。 */
    static final String DEFAULT_HOST = "127.0.0.1";

    /** Minecraft RCON EXEC_COMMAND 数据包可承载的最大命令字节数。 */
    private static final int MAX_COMMAND_BYTES = 1446;

    private final Logger logger;
    private final String host;
    private final int port;
    private final String password;
    private final ConnectionFactory connectionFactory;

    /**
     * 生命周期状态锁
     *
     * <p>只用于很短的状态操作：判断是否已停止 / 是否已有连接 / 是否正在连接、发布与移除连接。
     * <b>禁止</b>在持有该锁时进行网络连接、命令执行或任何 Socket 等待。
     */
    private final Object lifecycleLock = new Object();

    /**
     * 命令串行化锁
     *
     * <p>只保证同一条连接上同一时间只有一个命令。{@link #stop()} 不会获取它。
     */
    private final ReentrantLock commandLock = new ReentrantLock();

    /** 当前连接；由 {@link #lifecycleLock} 保护写，volatile 保证读可见性。 */
    private volatile Connection connection;

    /** 是否已停止（终态：不再接受新的连接与命令）。写操作由 {@link #lifecycleLock} 保护，volatile 保证读可见性。 */
    private volatile boolean stopped;

    /** 是否正在建立连接。由 {@link #lifecycleLock} 保护。 */
    private boolean connecting;

    /**
     * 使用默认地址（{@link #DEFAULT_HOST}）构造客户端
     *
     * @param logger   日志实现
     * @param port     Rcon 端口
     * @param password Rcon 密码
     */
    public RconClient(Logger logger, int port, String password) {
        this(logger, port, password, RconClient::openConnection);
    }

    /**
     * 使用默认地址及可注入连接工厂，供测试复用公开构造器路径。
     *
     * @param logger            日志实现
     * @param port              Rcon 端口
     * @param password          Rcon 密码
     * @param connectionFactory 连接工厂
     */
    RconClient(Logger logger, int port, String password, ConnectionFactory connectionFactory) {
        this(logger, DEFAULT_HOST, port, password, connectionFactory);
    }

    /**
     * 构造客户端
     *
     * <p>Host 在构造时确定，实例内部不提供 Setter —— 配置变化时由 Runtime 创建新的
     * {@code RconClient} 并替换引用，避免"连接已建立却悄悄换了目标地址"。
     *
     * @param logger   日志实现
     * @param host     Rcon 服务器地址（主机名 / IPv4 / IPv6 / 域名）
     * @param port     Rcon 端口
     * @param password Rcon 密码
     */
    public RconClient(Logger logger, String host, int port, String password) {
        this(logger, host, port, password, RconClient::openConnection);
    }

    RconClient(Logger logger, String host, int port, String password, ConnectionFactory connectionFactory) {
        if (logger == null) {
            throw new IllegalArgumentException("logger 不能为 null");
        }
        if (host == null || host.trim().isEmpty()) {
            throw new IllegalArgumentException("host 不能为空白");
        }
        if (connectionFactory == null) {
            throw new IllegalArgumentException("connectionFactory 不能为 null");
        }
        this.logger = logger;
        this.host = host;
        this.port = port;
        this.password = password == null ? "" : password;
        this.connectionFactory = connectionFactory;
    }

    /**
     * 打开一条真实的 RCON 连接
     *
     * <p>连接失败时的清理使用 {@link Rcon#close()}：此时连接尚未发布给其它线程，
     * 不存在"已发布请求持有库内部锁"的竞争，走库的正常关闭路径是安全的。
     */
    private static Connection openConnection(String host, int port, String password)
            throws AuthenticationException, IOException {
        Rcon rcon = new Rcon();
        rcon.setTimeout(SOCKET_TIMEOUT_MILLIS);
        try {
            rcon.connect(host, port, password.getBytes(StandardCharsets.UTF_8));
        } catch (AuthenticationException | IOException e) {
            try {
                if (rcon.getSocket() != null) {
                    rcon.close();
                }
            } catch (IOException closeError) {
                e.addSuppressed(closeError);
            }
            throw e;
        }
        return new RconConnection(rcon);
    }

    /** 尝试建立连接；已有连接或正在连接时跳过。网络连接在锁外，发布前检查停止状态，迟到连接尝试中止。连接失败记录日志。 */
    public void connect() {
        synchronized (lifecycleLock) {
            if (stopped) {
                logger.warn("Rcon 客户端已停止，忽略连接请求");
                return;
            }
            if (connection != null) {
                logger.warn("Rcon 已连接，无需重复连接");
                return;
            }
            if (connecting) {
                logger.warn("Rcon 正在连接中，忽略重复连接请求");
                return;
            }
            connecting = true;
        }

        Connection opened;
        try {
            // 锁外建连：主机名解析、TCP 握手与认证都可能耗时，持锁等待会让 stop() 无法及时返回。
            opened = connectionFactory.connect(host, port, password);
        } catch (AuthenticationException e) {
            finishConnecting();
            logger.error("Rcon 认证失败，请检查配置项是否正确");
            return;
        } catch (IOException e) {
            finishConnecting();
            logger.warn("Rcon 连接失败：{}", e.getClass().getSimpleName());
            return;
        } catch (RuntimeException e) {
            finishConnecting();
            throw e;
        }

        if (opened == null) {
            finishConnecting();
            throw new IllegalStateException("RCON connection factory 返回了 null");
        }

        if (publish(opened)) {
            logger.info("Rcon 连接成功！[host: {}, port: {}]", host, port);
        } else {
            // 连接期间实例已被 stop()，或已有其它线程发布了连接：
            // 迟到连接不发布，锁外尝试中止。
            abortQuietly(opened, null);
        }
    }

    /**
     * 在 commandLock 下串行执行命令。失败时清除对应引用并尝试中止连接；获取锁的顺序为 commandLock → lifecycleLock。
     *
     * @param command RCON 命令
     * @return 服务器响应
     * @throws RconException 命令为空、超长、未连接或执行失败
     */
    public String sendCommand(String command) throws RconException {
        if (command == null || command.trim().isEmpty()) {
            throw RconException.invalidCommand();
        }
        if (command.getBytes(StandardCharsets.UTF_8).length > MAX_COMMAND_BYTES) {
            throw RconException.invalidCommand("Rcon 命令超过最大长度（" + MAX_COMMAND_BYTES + " 字节）");
        }

        commandLock.lock();
        try {
            // stopped 与 connection 是两个概念：中止失败时连接引用会被保留，
            // 但客户端已经停止，命令一律得到明确的断开错误，不会复用该连接
            if (stopped) {
                throw RconException.clientDisconnected();
            }
            Connection current = connection;
            if (current == null) {
                throw RconException.clientDisconnected();
            }
            try {
                return current.command(command);
            } catch (IOException | RuntimeException e) {
                // 只清除仍然指向失败连接的引用：迟到的异常不得清掉别处已发布的新连接。
                discard(current);
                abortQuietly(current, e);
                throw RconException.commandFailed(e);
            }
        } finally {
            commandLock.unlock();
        }
    }

    /**
     * 停止客户端并尝试释放连接，不等待在途命令。不获取 commandLock，不在 lifecycleLock 内关闭 Socket；abort 失败时 stop 路径保留引用供重试。命令不自动重放。
     */
    public void stop() {
        Connection target;
        synchronized (lifecycleLock) {
            // 先禁止新的连接与命令；但不在确认释放前摘除引用
            stopped = true;
            target = connection;
        }

        if (target == null) {
            return;
        }

        logger.info("正在关闭 Rcon 客户端...");
        try {
            target.abort();
        } catch (Exception e) {
            // 中止失败：保留引用，后续 stop() 会再次尝试（不做连接恢复，只是不丢引用）
            logger.warn("Rcon 连接关闭失败，保留连接引用以便重试：{}", e.getClass().getSimpleName());
            return;
        }

        synchronized (lifecycleLock) {
            // 身份检查：只清除本次中止的连接
            if (connection == target) {
                connection = null;
            }
        }
        logger.info("Rcon 客户端资源已释放");
    }

    /**
     * 是否仍持有连接引用，不等于可执行命令；停止后 abort 失败时仍可能返回 true。
     *
     * @return 当前是否持有连接
     */
    public boolean isConnected() {
        return connection != null;
    }

    /** 结束"正在连接"标记 */
    private void finishConnecting() {
        synchronized (lifecycleLock) {
            connecting = false;
        }
    }

    /**
     * 发布新连接
     *
     * @param opened 刚建立的连接
     * @return true 表示已发布；false 表示实例已停止或已有连接，调用方应中止该连接
     */
    private boolean publish(Connection opened) {
        synchronized (lifecycleLock) {
            connecting = false;
            if (stopped || connection != null) {
                return false;
            }
            connection = opened;
            return true;
        }
    }

    /**
     * 清除仍然指向失败连接的引用
     *
     * <p>identity 检查不可省略：旧连接的迟到异常不能清除已经被替换的新连接。
     *
     * @param failed 失败的连接
     */
    private void discard(Connection failed) {
        synchronized (lifecycleLock) {
            if (connection == failed) {
                connection = null;
            }
        }
    }

    /**
     * 中止连接并吞掉异常（关闭路径不应因重复关闭而失败）
     *
     * @param target 目标连接
     * @param cause  触发中止的原始异常；非 null 时把中止异常挂为 suppressed
     */
    private void abortQuietly(Connection target, Throwable cause) {
        try {
            target.abort();
        } catch (Exception abortError) {
            if (abortError instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            if (cause != null) {
                cause.addSuppressed(abortError);
            } else {
                logger.warn("Rcon 连接释放失败：{}", abortError.getClass().getSimpleName());
            }
        }
    }

    interface ConnectionFactory {
        Connection connect(String host, int port, String password) throws AuthenticationException, IOException;
    }

    interface Connection {

        String command(String command) throws IOException;

        /** 直接中止底层 Socket，不使用会争用命令锁的库 close/disconnect。 */
        void abort() throws IOException;
    }

    /** {@link Rcon} 适配器 */
    private static final class RconConnection implements Connection {

        private final Rcon rcon;

        private RconConnection(Rcon rcon) {
            this.rcon = rcon;
        }

        @Override
        public String command(String command) throws IOException {
            return rcon.command(command);
        }

        /** 直接关闭 Socket，使阻塞读取退出，避免等待 RCON 库内部命令锁。 */
        @Override
        public void abort() throws IOException {
            Socket socket = rcon.getSocket();
            if (socket != null) {
                socket.close();
            }
        }
    }
}
