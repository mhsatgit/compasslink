#ifndef Stage
  #error Pass /DStage with the prepared offline payload.
#endif

[Setup]
AppId={{4A085640-5542-44E2-8568-1651666AA005}
AppName=CompassLink
AppPublisher=CompassLink
AppVersion={#AppVersion}
VersionInfoVersion={#AppVersion}
DefaultDirName={autopf}\CompassLink
DefaultGroupName=CompassLink
DisableDirPage=no
DisableWelcomePage=no
DisableProgramGroupPage=yes
UsePreviousAppDir=yes
PrivilegesRequired=admin
ArchitecturesAllowed=x64
ArchitecturesInstallIn64BitMode=x64
MinVersion=10.0.19045
LicenseFile={#Stage}\payload\LICENSES\CompassLink-LICENSE.txt
OutputBaseFilename=CompassLink-Setup
SetupIconFile={#AppIcon}
UninstallDisplayIcon={app}\CompassLink.exe
UninstallFilesDir={commonpf64}\CompassLink\Installer
WizardStyle=modern
Compression=lzma2/max
SolidCompression=yes
SetupLogging=yes
AppMutex=Local\CompassLink.Desktop
CloseApplications=yes
RestartApplications=no

[Files]
Source: "{#Stage}\payload\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs
Source: "{#Stage}\USB\*"; DestDir: "{code:UsbDirectory}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Tasks]
Name: desktopicon; Description: "Create a desktop shortcut"; Flags: unchecked
Name: network; Description: "Allow phone connections on private and domain networks"

[Icons]
Name: "{autoprograms}\CompassLink"; Filename: "{app}\CompassLink.exe"; WorkingDir: "{app}"
Name: "{autodesktop}\CompassLink"; Filename: "{app}\CompassLink.exe"; WorkingDir: "{app}"; Tasks: desktopicon

[Run]
Filename: "{app}\CompassLink.exe"; Description: "Launch CompassLink"; WorkingDir: "{app}"; Flags: postinstall nowait skipifsilent runasoriginaluser

[UninstallDelete]
Type: files; Name: "{code:UsbDirectory}\DriverSetup.log"
Type: files; Name: "{code:UsbDirectory}\DriverSetup.pending"

[Code]
const
  FirewallGroup = 'CompassLink {4A085640-5542-44E2-8568-1651666AA005}';
  UninstallKey = 'SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\{4A085640-5542-44E2-8568-1651666AA005}_is1';
  StatusReady = 0;
  StatusRestart = 3;
var
  driverPage: TInputOptionWizardPage;
  pendingRestart: Boolean;
  driverSummary: String;

function UsbDirectory(Param: String): String;
begin
  Result := ExpandConstant('{commonpf64}\CompassLink\Input');
end;

function UsbHost: String;
begin
  Result := AddBackslash(UsbDirectory('')) + 'CompassLink.GamepadHost.exe';
end;

function GetFileAttributes(FileName: String): LongWord;
  external 'GetFileAttributesW@kernel32.dll stdcall';

function IsRedirectedDirectory(Path: String): Boolean;
var
  Attributes: LongWord;
begin
  Attributes := GetFileAttributes(Path);
  Result := (Attributes <> $FFFFFFFF) and ((Attributes and $400) <> 0);
end;

function LegacyInstallerDirectory: String;
begin
  Result := ExpandConstant('{commonpf64}\CompassLink Input\Installer');
end;

function PrepareToInstall(var RestartNeeded: Boolean): String;
var
  Registered, OldUninstaller, Name, OldDirectory: String;
  Code: Integer;
begin
  Result := '';
  if IsRedirectedDirectory(ExpandConstant('{commonpf64}\CompassLink')) or
     IsRedirectedDirectory(UsbDirectory('')) or
     IsRedirectedDirectory(ExpandConstant('{commonpf64}\CompassLink\Installer')) then begin
    Result := 'Setup requires a regular Program Files folder for its elevated components.';
    Exit;
  end;

  if not RegQueryStringValue(HKLM64, UninstallKey, 'UninstallString', Registered) then Exit;
  OldUninstaller := RemoveQuotes(Registered);
  OldDirectory := LegacyInstallerDirectory;
  if CompareText(ExtractFileDir(OldUninstaller), OldDirectory) <> 0 then Exit;

  { A new uninstall directory needs a new log. Let the old uninstaller remove only its
    recorded files, using silent mode to retain its per-user pairing data. }
  Name := Lowercase(ExtractFileName(OldUninstaller));
  if (Length(Name) <> 12) or (Copy(Name, 1, 5) <> 'unins') or
     (Copy(Name, 9, 4) <> '.exe') or (StrToIntDef(Copy(Name, 6, 3), -1) < 0) or
     IsRedirectedDirectory(ExtractFileDir(OldDirectory)) or IsRedirectedDirectory(OldDirectory) or
     IsRedirectedDirectory(OldUninstaller) or not FileExists(OldUninstaller) then begin
    Result := 'Setup could not verify the older CompassLink uninstaller. Remove the earlier version from Installed apps and keep your saved data.';
    Exit;
  end;
  if not WizardSilent and
     (MsgBox('Replace the earlier CompassLink installation with the new folder layout? Saved phones, preferences, and the shared USB driver will be kept.',
        mbConfirmation, MB_YESNO or MB_DEFBUTTON2) <> IDYES) then begin
    Result := 'The earlier CompassLink installation was kept.';
    Exit;
  end;
  if not Exec(OldUninstaller, '/VERYSILENT /SUPPRESSMSGBOXES /NORESTART', OldDirectory,
      SW_HIDE, ewWaitUntilTerminated, Code) or (Code <> 0) or
      RegKeyExists(HKLM64, UninstallKey) then
    Result := 'The earlier CompassLink installation could not be removed. Close CompassLink and retry Setup, or use Installed apps to remove the old version while keeping saved data.';
end;

procedure InitializeWizard;
begin
  driverPage := CreateInputOptionPage(wpSelectTasks, 'Virtual input driver',
    'Enable USB keyboard, mouse and Xbox output',
    'CompassLink uses the signed usbip-win2 virtual USB host controller published by Vadym Hrynchyshyn. ' +
    'Setup can check your existing driver, install the bundled driver when needed, and test all three virtual devices. ' +
    'Windows manages driver trust and may display its own security prompts.', False, False);
  driverPage.Add('I approve installing the signed driver if needed and verifying virtual inputs');
end;

function NextButtonClick(CurPageID: Integer): Boolean;
var
  Target, ProtectedPath, LegacyPath: String;
begin
  Result := True;
  if CurPageID = wpSelectDir then begin
    Target := AddBackslash(Uppercase(WizardDirValue));
    ProtectedPath := AddBackslash(Uppercase(ExpandConstant('{commonpf64}\CompassLink')));
    LegacyPath := AddBackslash(Uppercase(ExpandConstant('{commonpf64}\CompassLink Input')));
    if ((Target <> ProtectedPath) and
        ((Pos(Target, ProtectedPath) = 1) or (Pos(ProtectedPath, Target) = 1))) or
       (Pos(Target, LegacyPath) = 1) or (Pos(LegacyPath, Target) = 1) then begin
      SuppressibleMsgBox('Choose the default CompassLink folder or a dedicated custom folder.', mbError, MB_OK, IDOK);
      Result := False;
    end;
  end;
  if (CurPageID = driverPage.ID) and not driverPage.Values[0] and not WizardSilent then
    Result := MsgBox('Continue with keyboard and mouse software input only? You can set up virtual USB later in Settings.',
      mbConfirmation, MB_YESNO or MB_DEFBUTTON2) = IDYES;
end;

procedure RemoveRule(Policy: Variant; Name: String);
var
  Existing: Variant;
begin
  try
    Existing := Policy.Rules.Item(Name);
  except
    Exit;
  end;
  if Existing.Grouping = FirewallGroup then
    Policy.Rules.Remove(Name)
  else
    RaiseException('Another program owns the firewall rule ' + Name);
end;

procedure AddRule(Policy: Variant; Name: String; Protocol: Integer; Ports: String);
var
  Rule: Variant;
begin
  Rule := CreateOleObject('HNetCfg.FWRule');
  Rule.Name := Name;
  Rule.Grouping := FirewallGroup;
  Rule.Description := 'CompassLink secure Android receiver and local discovery';
  Rule.ApplicationName := ExpandConstant('{app}\runtime\node.exe');
  Rule.Protocol := Protocol;
  Rule.LocalPorts := Ports;
  Rule.RemoteAddresses := 'LocalSubnet';
  Rule.Direction := 1;
  Rule.Profiles := 3;
  Rule.Action := 1;
  Rule.Enabled := True;
  Policy.Rules.Add(Rule);
end;

procedure SetFirewall(Enabled: Boolean);
var
  Policy: Variant;
begin
  Policy := CreateOleObject('HNetCfg.FwPolicy2');
  RemoveRule(Policy, 'CompassLink TCP 8766');
  RemoveRule(Policy, 'CompassLink UDP Discovery');
  if Enabled then begin
    AddRule(Policy, 'CompassLink TCP 8766', 6, '8766');
    AddRule(Policy, 'CompassLink UDP Discovery', 17, '5353,8766');
  end;
end;

procedure VerifyApplicationFiles;
var
  Files: TArrayOfString;
  Index: Integer;
begin
  SetArrayLength(Files, 7);
  Files[0] := ExpandConstant('{app}\CompassLink.exe');
  Files[1] := ExpandConstant('{app}\PresentationFramework.dll');
  Files[2] := ExpandConstant('{app}\runtime\node.exe');
  Files[3] := ExpandConstant('{app}\app\pc\desktop-runtime.js');
  Files[4] := ExpandConstant('{app}\app\native\InputEngine.exe');
  Files[5] := ExpandConstant('{app}\app\native\Bluetooth\BluetoothHost.exe');
  Files[6] := UsbHost;
  for Index := 0 to GetArrayLength(Files) - 1 do
    if not FileExists(Files[Index]) then RaiseException('Installation verification failed. Missing ' + Files[Index]);
end;

procedure SetupDriver;
var
  ExitCode: Integer;
  Mode, Message: String;
  Answer: Integer;
begin
  if not driverPage.Values[0] or WizardSilent then begin
    driverSummary := 'Virtual USB setup was skipped. To enable Xbox and USB HID inputs, open Settings and choose Repair driver.';
    Log(driverSummary);
    Exit;
  end;

  WizardForm.StatusLabel.Caption := 'Checking and verifying virtual input. This may take a few minutes.';
  repeat
    Mode := '--driver-verify';
    if Exec(UsbHost, '--driver-status', UsbDirectory(''), SW_HIDE, ewWaitUntilTerminated, ExitCode) then begin
      if ExitCode = 2 then Mode := '--driver-install';
      if ExitCode = StatusRestart then begin
        pendingRestart := True;
        driverSummary := 'Restart Windows, then open CompassLink Settings and choose Verify driver to finish virtual input setup.';
        Log(driverSummary);
        Exit;
      end;
    end;
    if not Exec(UsbHost, Mode, UsbDirectory(''), SW_HIDE, ewWaitUntilTerminated, ExitCode) then
      Message := 'Windows could not start the driver setup helper. Error ' + IntToStr(ExitCode) + '.'
    else if ExitCode = StatusReady then begin
      driverSummary := 'Virtual USB keyboard, mouse and Xbox input were verified.';
      Log(driverSummary);
      Exit;
    end
    else if ExitCode = StatusRestart then begin
      pendingRestart := True;
      driverSummary := 'Restart Windows, then open CompassLink Settings and choose Verify driver to finish virtual input setup.';
      Log(driverSummary);
      Exit;
    end
    else
      Message := 'Virtual input verification failed (code ' + IntToStr(ExitCode) + '). ' +
        'See the driver report at ' + AddBackslash(UsbDirectory('')) + 'DriverSetup.log.';

    Log(Message);
    Answer := MsgBox(Message + #13#10 + #13#10 +
      'Retry the check, Ignore to finish with virtual USB unverified, or Abort to cancel setup.',
      mbError, MB_ABORTRETRYIGNORE or MB_DEFBUTTON2);
    if Answer = IDABORT then RaiseException('CompassLink setup cancelled after driver verification failed.');
  until Answer <> IDRETRY;
  driverSummary := 'Virtual USB is unverified. Open CompassLink Settings for driver verification and troubleshooting.';
end;

procedure CurStepChanged(Step: TSetupStep);
begin
  if Step <> ssPostInstall then Exit;
  VerifyApplicationFiles;
  SetupDriver;
  try
    SetFirewall(WizardIsTaskSelected('network'));
  except
    Log(GetExceptionMessage);
    SuppressibleMsgBox('Windows Firewall could not apply the CompassLink rules. If local connections fail, check network policy in Windows Settings.',
      mbInformation, MB_OK, IDOK);
  end;
end;

procedure CurPageChanged(PageID: Integer);
begin
  if (PageID = wpFinished) and (driverSummary <> '') then
    WizardForm.FinishedLabel.Caption := WizardForm.FinishedLabel.Caption + #13#10 + #13#10 + driverSummary;
end;

function NeedRestart: Boolean;
begin
  Result := pendingRestart;
end;

procedure CurUninstallStepChanged(Step: TUninstallStep);
var
  Code: Integer;
begin
  if Step <> usUninstall then Exit;
  try
    SetFirewall(False);
  except
    Log(GetExceptionMessage);
  end;
  if not UninstallSilent and (MsgBox('Remove the current desktop user''s CompassLink pairing information and preferences? ' +
    'Choose No to keep the data for a future installation.', mbConfirmation, MB_YESNO or MB_DEFBUTTON2) = IDYES) then begin
    if not Exec(UsbHost, '--remove-current-user-data', UsbDirectory(''), SW_HIDE, ewWaitUntilTerminated, Code) or (Code <> 0) then
      MsgBox('CompassLink could not remove the current desktop user''s saved data. ' +
        'The user can remove their CompassLink folder under Local AppData.', mbInformation, MB_OK);
  end;
end;
