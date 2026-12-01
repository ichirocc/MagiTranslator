package ai.onnxruntime;

/** Drop-in replacement: errors from the Rust ONNX interpreter, with ORT's error codes. */
public class OrtException extends Exception {
    public enum OrtErrorCode {
        ORT_OK, ORT_FAIL, ORT_INVALID_ARGUMENT, ORT_NO_SUCHFILE, ORT_NO_MODEL, ORT_ENGINE_ERROR, ORT_RUNTIME_EXCEPTION,
        ORT_INVALID_PROTOBUF, ORT_MODEL_LOADED, ORT_NOT_IMPLEMENTED, ORT_INVALID_GRAPH, ORT_EP_FAIL, ORT_JAVA_UNKNOWN
    }

    private final OrtErrorCode code;

    public OrtException(String message) { this(OrtErrorCode.ORT_FAIL, message); }
    public OrtException(OrtErrorCode code, String message) { super(message); this.code = code; }

    public OrtErrorCode getCode() { return code; }
}
