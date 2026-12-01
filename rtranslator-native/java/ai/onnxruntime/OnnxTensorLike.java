package ai.onnxruntime;

/**
 * Drop-in replacement of onnxruntime's OnnxTensorLike, the base class of OnnxTensor: libraries compiled
 * against onnxruntime refer to it (android-vad's Silero TensorMap closes its tensors through it).
 */
public abstract class OnnxTensorLike implements OnnxValue {
    @Override public abstract void close();
}
