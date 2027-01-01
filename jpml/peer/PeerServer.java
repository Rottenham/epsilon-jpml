import com.epsilon.agent.observe.Observation;
import com.epsilon.agent.observe.ObservationBatch;
import com.epsilon.agent.observe.ObservationSchema;
import com.epsilon.agent.policy.BatchedPolicy;
import com.epsilon.agent.policy.ModelFamily;
import com.epsilon.agent.policy.PolicyOptions;
import com.epsilon.agent.policy.Series;
import com.epsilon.agent.runtime.Kernels;
import com.epsilon.agent.runtime.NetworkRuntime;
import com.epsilon.agent.runtime.Precision;
import com.epsilon.mahjong.rules.Variant;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * 用旧版程序（u4 的 JAR）打开模型，替 v4.1 出牌。v4.1 的 PeerPolicy 启动它，局面从标准输入来，选中的动作编号从标准输出回。
 *
 * <p>用法：java -cp u4.jar PeerServer.java 模型目录
 */
public final class PeerServer {

  private static final int ENCODERS = 8;
  private static final int SLOTS = 2;
  private static final int READY_BATCHES = 4;

  private static DataOutputStream out;
  private static BatchedPolicy policy;

  public static void main(String[] args) throws Exception {
    out =
        new DataOutputStream(
            new BufferedOutputStream(new FileOutputStream(FileDescriptor.out), 1 << 16));
    System.setOut(System.err);
    var in = new DataInputStream(new BufferedInputStream(System.in, 1 << 16));
    var variant = Variant.valueOf(in.readUTF());
    String fingerprint = in.readUTF();
    String device = in.readUTF();
    var precision = Precision.valueOf(in.readUTF());
    var kernels = Kernels.valueOf(in.readUTF());
    int maxBatch = in.readInt();
    String problem = "";
    if (!fingerprint.equals(ObservationSchema.of(variant).fingerprint())) {
      problem = "The observation formats differ";
    }
    NetworkRuntime runtime =
        device.equals("cpu") ? null : new NetworkRuntime(ENCODERS, SLOTS, READY_BATCHES);
    try {
      if (problem.isEmpty()) {
        policy =
            (BatchedPolicy)
                ModelFamily.of(Series.PRISM)
                    .open(
                        Path.of(args[0]),
                        variant,
                        new PolicyOptions(device, precision, maxBatch, kernels),
                        runtime);
      }
    } catch (Exception | LinkageError failure) {
      failure.printStackTrace();
      problem = failure.toString();
    }
    out.writeUTF(problem);
    out.flush();
    if (problem.isEmpty()) {
      serve(in, variant);
      policy.close();
    }
    if (runtime != null) runtime.close();
    System.exit(0);
  }

  private static void serve(DataInputStream in, Variant variant) throws IOException {
    var reader = new Observation(variant);
    while (true) {
      int id;
      try {
        id = in.readInt();
      } catch (EOFException closed) {
        return;
      }
      int[] longs = new int[in.readInt()];
      int total = 0;
      for (int index = 0; index < longs.length; index++) total += longs[index] = in.readInt();
      long[] words = new long[total];
      ByteBuffer.wrap(in.readNBytes(total * Long.BYTES)).asLongBuffer().get(words);
      var batch = new ObservationBatch(variant, total);
      int start = 0;
      for (int length : longs) {
        batch.add(reader.bind(words, start));
        start += length;
      }
      var attempt = policy.tryAcquire(0);
      while (!attempt.acquired()) {
        attempt.available().join();
        attempt = policy.tryAcquire(0);
      }
      int[] chosen = new int[longs.length];
      CompletableFuture<Void> done;
      try {
        done = policy.choose(batch, chosen, attempt.ingress());
      } catch (RuntimeException failure) {
        done = CompletableFuture.failedFuture(failure);
      }
      done.whenComplete((answered, failure) -> answer(id, chosen, failure));
    }
  }

  private static synchronized void answer(int id, int[] chosen, Throwable failure) {
    try {
      out.writeInt(id);
      if (failure == null) {
        out.writeUTF("");
        for (int action : chosen) out.writeInt(action);
      } else {
        Throwable cause = failure instanceof CompletionException ? failure.getCause() : failure;
        cause.printStackTrace();
        out.writeUTF(cause.toString());
      }
      out.flush();
    } catch (IOException closed) {
      System.exit(1);
    }
  }
}
