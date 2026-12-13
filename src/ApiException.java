public class ApiException extends RuntimeException {
    public final int code;
    public ApiException(int code, String msg) { super(msg); this.code = code; }
}
