package com.epsilon.prism.inference;

import com.epsilon.agent.observe.Observation;
import com.epsilon.agent.observe.ObservationBatch;
import com.epsilon.agent.observe.ObservationSchema;
import com.epsilon.agent.policy.BatchCompletion;
import com.epsilon.agent.policy.BatchedPolicy;
import com.epsilon.agent.policy.Evaluation;
import com.epsilon.agent.policy.PolicyOptions;
import com.epsilon.agent.policy.Series;
import com.epsilon.agent.runtime.DecisionInferenceIngress;
import com.epsilon.mahjong.rules.Variant;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * この版では読めないモデルを、そのモデルを作った版の別プロセスに打たせる方策。記録 O をそのまま送り、選んだ手の番号を受け取る。O の形式が
 * 同じことは、起動した時にフィンガープリントで確かめる。
 */
public final class PeerPolicy implements BatchedPolicy {

  /** 方策のディレクトリにこのファイルがあれば、別プロセスで打つ。中身は java コマンドの引数。 */
  private static final String ARGUMENTS = "peer.args";

  /** 同時に送っておくバッチの数の上限。 */
  private static final int IN_FLIGHT = 4;

  private static final long CLOSE_SECONDS = 30;

  private record Pending(int[] chosen, int size, CompletableFuture<Void> done) {}

  private final Variant variant;
  private final String label;
  private final int maxBatch;
  private final Process process;
  private final DataInputStream in;
  private final DataOutputStream out;
  private final Map<Integer, Pending> pending = new ConcurrentHashMap<>();

  private int next;
  private int acquired;
  private CompletableFuture<Void> available = new CompletableFuture<>();
  private volatile IOException failure;

  private PeerPolicy(Path checkpoint, Variant variant, PolicyOptions options) throws IOException {
    this.variant = variant;
    label = Series.PRISM.label(checkpoint);
    maxBatch = options.maxBatch();
    process =
        new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "@" + ARGUMENTS)
            .directory(checkpoint.toFile())
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start();
    in = new DataInputStream(new BufferedInputStream(process.getInputStream(), 1 << 16));
    out = new DataOutputStream(new BufferedOutputStream(process.getOutputStream(), 1 << 16));
    try {
      out.writeUTF(variant.name());
      out.writeUTF(ObservationSchema.of(variant).fingerprint());
      out.writeUTF(options.device());
      out.writeUTF(options.precision().name());
      out.writeUTF(options.kernels().name());
      out.writeInt(maxBatch);
      out.flush();
      String problem = in.readUTF();
      if (!problem.isEmpty()) throw new IOException(problem);
    } catch (IOException refused) {
      process.destroyForcibly();
      throw new IOException("The peer process did not open " + checkpoint, refused);
    }
    Thread.ofPlatform().daemon().name("peer-answers").start(this::receive);
  }

  /** このディレクトリのモデルを別プロセスに打たせるか。 */
  public static boolean serves(Path checkpoint) {
    return Files.isRegularFile(checkpoint.resolve(ARGUMENTS));
  }

  /** 別プロセスを起動し、モデルを開かせる。 */
  public static PeerPolicy open(Path checkpoint, Variant variant, PolicyOptions options)
      throws IOException {
    return new PeerPolicy(checkpoint, variant, options);
  }

  @Override
  public Variant variant() {
    return variant;
  }

  @Override
  public String label() {
    return label;
  }

  @Override
  public int admission(Observation observation) {
    return 0;
  }

  @Override
  public int maxBatch(int admission) {
    return maxBatch;
  }

  @Override
  public synchronized DecisionInferenceIngress.Attempt tryAcquire(int admission) {
    if (acquired == IN_FLIGHT) return DecisionInferenceIngress.Attempt.blocked(available);
    acquired++;
    return DecisionInferenceIngress.Attempt.acquired(
        new DecisionInferenceIngress(this, null, this::release));
  }

  private void release() {
    CompletableFuture<Void> freed;
    synchronized (this) {
      acquired--;
      freed = available;
      available = new CompletableFuture<>();
    }
    freed.complete(null);
  }

  @Override
  public synchronized boolean needsWork() {
    return acquired <= IN_FLIGHT / 2;
  }

  @Override
  public BatchCompletion choose(
      ObservationBatch batch, int[] chosen, DecisionInferenceIngress reservation) {
    DecisionInferenceIngress.Ownership ownership = reservation.handoff(this);
    var done = new CompletableFuture<Void>();
    var completion =
        new BatchCompletion(done.whenComplete((answered, failed) -> ownership.release()));
    try {
      if (batch.variant() != variant) {
        throw new IllegalArgumentException("Variant mismatch: " + batch.variant());
      }
      send(batch, new Pending(chosen, batch.size(), done));
    } catch (IOException | RuntimeException failed) {
      done.completeExceptionally(failed);
    }
    return completion;
  }

  private void send(ObservationBatch batch, Pending request) throws IOException {
    int longs = batch.start(batch.size() - 1) + batch.longs(batch.size() - 1);
    ByteBuffer words = ByteBuffer.allocate(longs * Long.BYTES);
    words.asLongBuffer().put(batch.words(), 0, longs);
    synchronized (out) {
      int id = next++;
      pending.put(id, request);
      if (failure != null) throw failure;
      out.writeInt(id);
      out.writeInt(batch.size());
      for (int index = 0; index < batch.size(); index++) out.writeInt(batch.longs(index));
      out.write(words.array());
      out.flush();
    }
  }

  private void receive() {
    try {
      while (true) {
        Pending request = pending.remove(in.readInt());
        String problem = in.readUTF();
        if (!problem.isEmpty()) {
          request.done.completeExceptionally(new IllegalStateException("Peer: " + problem));
          continue;
        }
        for (int index = 0; index < request.size; index++) request.chosen[index] = in.readInt();
        request.done.complete(null);
      }
    } catch (IOException ended) {
      failure = new IOException("The peer process ended", ended);
      for (Integer id : pending.keySet()) {
        Pending request = pending.remove(id);
        if (request != null) request.done.completeExceptionally(failure);
      }
    }
  }

  /** 別プロセスは選んだ手だけを返すので、価値は出せない。 */
  @Override
  public Evaluation evaluate(Observation observation) {
    throw new UnsupportedOperationException("A peer policy only chooses actions");
  }

  @Override
  public void close() {
    try {
      synchronized (out) {
        out.close();
      }
      if (!process.waitFor(CLOSE_SECONDS, TimeUnit.SECONDS)) process.destroyForcibly();
    } catch (IOException ended) {
      process.destroyForcibly();
    } catch (InterruptedException interrupted) {
      process.destroyForcibly();
      Thread.currentThread().interrupt();
    }
  }
}
