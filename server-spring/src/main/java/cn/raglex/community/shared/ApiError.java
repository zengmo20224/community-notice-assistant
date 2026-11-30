package cn.raglex.community.shared;

public class ApiError extends RuntimeException {
    private final int status;
    public ApiError(int status,String message){super(message); this.status=status;}
    public int status(){return status;}
}
