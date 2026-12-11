package net.doudegua.agent;

/**
 * JSON-RPC 层或子进程通信失败。
 * <p>
 * 注意错误分流：模型/凭据这类"业务失败"走 session.event 里的 turn/end，
 * 不会变成 JSON-RPC error。只有协议、参数、进程层面的问题才走这个异常。
 */
public class DshRpcException extends RuntimeException {

    private final int code;

    public DshRpcException(int code, String message) {
        super(message);
        this.code = code;
    }

    public DshRpcException(int code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public int getCode() {
        return code;
    }
}
