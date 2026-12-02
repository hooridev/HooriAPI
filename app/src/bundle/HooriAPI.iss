; The Windows installer of HooriAPI, built from the app image produced by `mvn -Pbundle verify`:
;   ISCC /DVersion=X.Y.Z app\src\bundle\HooriAPI.iss
; Installs per-user into %LOCALAPPDATA%\Programs\HooriAPI without administrator privileges.

#ifndef Version
  #error Pass the version: ISCC /DVersion=X.Y.Z HooriAPI.iss
#endif
; Windows requires numeric version components, such as 0.1.0 from 0.1.0-nightly.202612020607.
#define Core Copy(Version, 1, Pos("-", Version + "-") - 1)
#define NumericVersion Copy(Core, 1, Pos("+", Core + "+") - 1)
#define Bundle "..\..\target\bundle"

[Setup]
AppId=dev.hoori.api
AppName=HooriAPI
AppVersion={#Version}
VersionInfoVersion={#NumericVersion}
AppPublisher=HooriAPI contributors
AppCopyright=Copyright (C) Patrick Trautmann and the HooriAPI contributors
AppPublisherURL=https://api.hoori.dev
AppSupportURL=https://api.hoori.dev
AppUpdatesURL=https://api.hoori.dev
UninstallDisplayName=HooriAPI
DefaultDirName={localappdata}\Programs\HooriAPI
DisableDirPage=yes
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
SetupIconFile={#Bundle}\HooriAPI.ico
LicenseFile=..\..\..\LICENSE
UninstallDisplayIcon={app}\HooriAPI.exe
OutputDir={#Bundle}
OutputBaseFilename=HooriAPI-{#Version}-windows-x64-setup
WizardStyle=modern

[Files]
Source: "{#Bundle}\image\HooriAPI\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
; Matches Window.identity so pinned taskbar icons group with running windows.
Name: "{autoprograms}\HooriAPI"; Filename: "{app}\HooriAPI.exe"; AppUserModelID: "dev.hoori.api"

[UninstallDelete]
Type: filesandordirs; Name: "{app}"

[Code]
function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  Folder: String;
begin
  Folder := ExpandConstant('{localappdata}\Programs\HooriAPI');
  if CompareText(RemoveBackslashUnlessRoot(ExpandConstant('{app}')), Folder) <> 0 then
    Result := 'HooriAPI installs only into ' + Folder + '.';
end;
