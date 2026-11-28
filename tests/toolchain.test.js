const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const os = require("node:os");
const { spawnSync } = require("node:child_process");
const path = require("node:path");

test(
  "PowerShell scripts parse and ADB follows the SDK, PATH and user cache in order",
  { skip: process.platform !== "win32" },
  (t) => {
    // Windows runners can pass an 8.3 path in TEMP that PowerShell expands.
    const temp = fs.realpathSync.native(os.tmpdir());
    const fixture = fs.mkdtempSync(path.join(temp, "compasslink-sdk-"));
    t.after(() => fs.rmSync(fixture, { recursive: true, force: true }));
    const checkout = path.join(fixture, "checkout");
    fs.mkdirSync(path.join(checkout, "scripts"), { recursive: true });
    fs.mkdirSync(path.join(checkout, "android"));
    fs.copyFileSync(
      path.join(__dirname, "..", "scripts", "toolchain.ps1"),
      path.join(checkout, "scripts", "toolchain.ps1"),
    );
    const sdk = path.join(fixture, "Android SDK é");
    const adb = path.join(sdk, "platform-tools", "adb.exe");
    fs.mkdirSync(path.dirname(adb), { recursive: true });
    fs.writeFileSync(adb, "fixture");
    const pathAdb = path.join(fixture, "bin", "adb.exe");
    const cachedAdb = path.join(
      fixture,
      "CompassLink3D",
      "platform-tools",
      "37.0.3",
      "adb.exe",
    );
    for (const executable of [pathAdb, cachedAdb]) {
      fs.mkdirSync(path.dirname(executable), { recursive: true });
      fs.writeFileSync(executable, "fixture");
    }
    const jdk = path.join(fixture, "Android Studio", "jbr");
    fs.mkdirSync(path.join(jdk, "bin"), { recursive: true });
    fs.writeFileSync(path.join(jdk, "bin", "java.exe"), "fixture");
    fs.writeFileSync(path.join(jdk, "bin", "javac.exe"), "fixture");
    fs.writeFileSync(path.join(jdk, "release"), 'JAVA_VERSION="25.0.9"\n');
    const properties = path.join(checkout, "android", "local.properties");
    const original = `# Owned by Android Studio\nsdk.dir=${sdk
      .replaceAll("\\", "\\\\")
      .replace(":", "\\:")
      .replace("é", "\\u00e9")}\n`;
    fs.writeFileSync(properties, original);

    const result = spawnSync(
      "powershell.exe",
      [
        "-NoProfile",
        "-ExecutionPolicy",
        "Bypass",
        "-Command",
        `
    $ErrorActionPreference = 'Stop'
    Get-ChildItem scripts/*.ps1 | ForEach-Object {
      $tokens = $null; $errors = $null
      [void][Management.Automation.Language.Parser]::ParseFile($_.FullName, [ref]$tokens, [ref]$errors)
      if ($errors.Count) { throw ($errors | Out-String) }
    }
    [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)
    . (Join-Path $env:COMPASS_TEST_CHECKOUT 'scripts/toolchain.ps1')
    Initialize-AndroidBuild
    $locations = @{
      java = $env:JAVA_HOME
      sdk = $env:ANDROID_HOME
      sdkRoot = $env:ANDROID_SDK_ROOT
      adb = Resolve-Adb
    }
    $compassProjectRoot = $PWD.Path + '/unused-sdk-fixture'
    $env:ANDROID_HOME = 'C:\\external\\android-sdk'
    $locations.sdkWithoutProperties = Resolve-AndroidSdk
    Remove-Item Env:ANDROID_HOME
    $env:ANDROID_SDK_ROOT = 'C:\\external\\legacy-sdk'
    $locations.sdkFromLegacyEnvironment = Resolve-AndroidSdk
    $env:ANDROID_SDK_ROOT = Join-Path $env:COMPASS_TEST_CHECKOUT 'missing-sdk'
    $env:PATH = Join-Path $env:LOCALAPPDATA 'bin'
    $locations.adbFromPath = Resolve-Adb -Bootstrap
    $env:PATH = ''
    $locations.adbFromCache = Resolve-Adb -Bootstrap
    $locations | ConvertTo-Json -Compress
  `,
      ],
      {
        cwd: path.join(__dirname, ".."),
        encoding: "utf8",
        windowsHide: true,
        env: {
          ...process.env,
          COMPASS_TEST_CHECKOUT: checkout,
          LOCALAPPDATA: fixture,
          ANDROID_STUDIO_JBR: jdk,
          ANDROID_HOME: "C:\\external\\unused-sdk",
          ANDROID_SDK_ROOT: "C:\\external\\unused-legacy-sdk",
        },
      },
    );
    assert.equal(result.status, 0, result.stderr || result.error?.message);
    const locations = JSON.parse(result.stdout);
    assert.equal(locations.java, jdk);
    assert.equal(locations.sdk, sdk);
    assert.equal(locations.sdkRoot, sdk);
    assert.equal(locations.adb, adb);
    assert.equal(locations.adbFromPath, pathAdb);
    assert.equal(locations.adbFromCache, cachedAdb);
    assert.equal(locations.sdkWithoutProperties, "C:\\external\\android-sdk");
    assert.equal(
      locations.sdkFromLegacyEnvironment,
      "C:\\external\\legacy-sdk",
    );
    assert.equal(fs.readFileSync(properties, "utf8"), original);
  },
);
