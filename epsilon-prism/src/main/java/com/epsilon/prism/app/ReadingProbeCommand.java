package com.epsilon.prism.app;

import ai.djl.Device;
import com.epsilon.agent.app.Context;
import com.epsilon.agent.app.Named;
import com.epsilon.agent.app.Outcome;
import com.epsilon.agent.run.DurableFiles;
import com.epsilon.agent.run.RunDirectory;
import com.epsilon.agent.run.SettingsRows;
import com.epsilon.agent.runtime.RuntimeSettings;
import com.epsilon.agent.settings.Key;
import com.epsilon.agent.settings.Layer;
import com.epsilon.agent.settings.Presence;
import com.epsilon.agent.settings.Range;
import com.epsilon.agent.settings.Settings;
import com.epsilon.prism.learn.CohortStore;
import com.epsilon.prism.learn.ReadingProbe;
import com.epsilon.prism.rows.CohortWriter;
import com.epsilon.prism.rows.Row;
import com.epsilon.prism.settings.FittingSettings;
import com.epsilon.prism.settings.PrismSettings;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.IntStream;

@Named(
    value = "reading-probe",
    doc = "Measure each version's reading heads (tenpai, waits, deal-in tiles and points) against a cohort's oracle labels")
public record ReadingProbeCommand(
    @Key(doc = "Run containing the cohort", presence = Presence.REQUIRED) Path run,
    @Key(doc = "Cohort number", presence = Presence.REQUIRED) @Range(min = 1) int cohort,
    @Key(doc = "Version directories (holding model.json)", presence = Presence.REQUIRED) List<Path> versions,
    @Key(doc = "Report directory", presence = Presence.REQUIRED) Path out,
    @Key(doc = "Holdout rows to measure, spread evenly over the cohort", value = "200000") @Range(min = 1) int rows,
    @Key(doc = "Device for the forward pass (cpu, gpu0, ...)", value = "gpu0") String device)
    implements PrismCommand {

  @Override
  public Outcome run(Context<PrismSettings> context) throws IOException {
    var recorded =
        new SettingsRows(new RunDirectory(run))
            .read().reversed().stream()
                .filter(row -> row.from() <= cohort)
                .findFirst()
                .orElseThrow(() -> new IOException("No settings for cohort " + cohort));
    var layers = new ArrayList<Layer>();
    layers.add(recorded.layer());
    layers.addAll(context.layers());
    Settings.section(RuntimeSettings.class, "runtime", layers).value().apply();
    FittingSettings fitting = Settings.section(FittingSettings.class, "fit", layers).value();
    var report = new LinkedHashMap<String, Object>();
    try (var store = new CohortStore()) {
      store.addCohort(CohortWriter.directory(run, cohort));
      int[] all = store.select(cohort, cohort, index -> index.purpose() == Row.Purpose.HOLDOUT);
      int stride = Math.max(1, all.length / rows);
      int[] chosen = IntStream.range(0, Math.min(rows, all.length)).map(i -> all[i * stride]).toArray();
      for (Path version : versions) {
        report.put(version.toString(), ReadingProbe.run(store, chosen, version, fitting, Device.fromName(device)));
      }
      report.put("rows", Arrays.asList(chosen.length, all.length));
    }
    DurableFiles.write(
        out.resolve("reading-probe.json"),
        new GsonBuilder().serializeNulls().setPrettyPrinting().serializeSpecialFloatingPointValues().create().toJson(report));
    return Outcome.ok("Wrote the reading probe to " + out);
  }
}
