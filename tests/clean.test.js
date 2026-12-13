const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const { spawnSync } = require("node:child_process");

test(
  "clean build removes generated output while preserving local IDE settings and runtime files",
  {
    skip: process.platform !== "win32",
  },
  (t) => {
    const root = fs.mkdtempSync(
      path.join(os.tmpdir(), "compasslink-clean-test-"),
    );
    t.after(() => {
      const relative = path.relative(os.tmpdir(), root);
      assert.ok(
        relative.startsWith("compasslink-clean-test-") &&
          !relative.includes(path.sep),
      );
      fs.rmSync(root, { recursive: true, force: true });
    });
    function write(relative, content = "fixture") {
      const file = path.join(root, relative);
      fs.mkdirSync(path.dirname(file), { recursive: true });
      fs.writeFileSync(file, content);
    }
    const cleanScript = "scripts/clean.ps1";
    write(
      cleanScript,
      fs.readFileSync(path.join(__dirname, "..", cleanScript)),
    );
    const generated = [
      "android/.gradle/state",
      "android/.kotlin/state",
      "android/app/.cxx/state",
      "android/build/report.txt",
      "android/app/build/outputs/apk/debug/app-debug.apk",
      "android/app/build/intermediates/state",
      "pc/windows/desktop/bin/Release/app.dll",
      "pc/windows/bluetooth-host/obj/project.assets.json",
      "pc/windows/gamepad-host/bin/Release/host.dll",
    ];
    const retained = [
      "android/app/src/main/source.kt",
      "android/.idea/workspace.xml",
      "android/local.properties",
      ".tools/gamepad/HIDMaestro.Core.dll",
      ".tools/windows-input/InputEngine.dll",
      ".tools/record-setup/phone.ps1",
      "work/notes.md",
      "pc/windows/desktop/CompassLink.csproj",
      "outputs/recording/take.mp4",
      "profiles/controller-profiles.json",
      "dist/CompassLink-V1.0.0/CompassLink-Setup.exe",
    ];
    for (const file of [...generated, ...retained]) write(file);
    const result = spawnSync(
      "powershell.exe",
      [
        "-NoProfile",
        "-ExecutionPolicy",
        "Bypass",
        "-File",
        path.join(root, cleanScript),
        "-BuildCaches",
      ],
      { cwd: root, encoding: "utf8", windowsHide: true },
    );
    assert.equal(result.status, 0, result.stderr || result.error?.message);
    for (const file of generated)
      assert.equal(fs.existsSync(path.join(root, file)), false, file);
    for (const file of retained)
      assert.equal(
        fs.readFileSync(path.join(root, file), "utf8"),
        "fixture",
        file,
      );
  },
);
