package com.epsilon.prism.app;

import ai.djl.Device;
import com.epsilon.agent.app.Context;
import com.epsilon.agent.app.Named;
import com.epsilon.agent.app.Outcome;
import com.epsilon.agent.run.DurableFiles;
import com.epsilon.agent.runtime.RuntimeSettings;
import com.epsilon.agent.settings.Key;
import com.epsilon.agent.settings.Presence;
import com.epsilon.agent.settings.Settings;
import com.epsilon.prism.learn.DangerScore;
import com.epsilon.prism.settings.PrismSettings;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;

@Named(
    value = "danger-score",
    doc = "Score recorded discards made while facing a riichi with each version's deal-in (DANGER) reading head")
public record DangerScoreCommand(
    @Key(doc = "Faced-riichi record file written by a duel (-Depsilon.facedRiichi)", presence = Presence.REQUIRED) Path records,
    @Key(doc = "Version directories (holding model.json)", presence = Presence.REQUIRED) List<Path> versions,
    @Key(doc = "Report directory", presence = Presence.REQUIRED) Path out,
    @Key(doc = "Device for the forward pass (cpu, gpu0, ...)", value = "cpu") String device)
    implements PrismCommand {

  @Override
  public Outcome run(Context<PrismSettings> context) throws IOException {
    Settings.section(RuntimeSettings.class, "runtime", context.layers()).value().apply();
    var report = new LinkedHashMap<String, Object>();
    for (Path version : versions) {
      report.put(version.toString(), DangerScore.run(records, version, Device.fromName(device)));
    }
    DurableFiles.write(
        out.resolve("danger-score.json"), new GsonBuilder().setPrettyPrinting().create().toJson(report));
    return Outcome.ok("Wrote the danger score to " + out);
  }
}
