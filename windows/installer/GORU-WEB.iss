#define MyAppName "GORU WEB"
#define MyAppVersion "1.0.0"
#define MyAppPublisher "GORU WEB"
#define MyAppExeName "GORU WEB.exe"

[Setup]
AppId={{7E9BCE64-7A43-4C43-9B18-0B1F2F0A8B91}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppPublisher={#MyAppPublisher}
DefaultDirName={autopf}\GORU WEB
DefaultGroupName=GORU WEB
OutputDir=..\..\..\dist
OutputBaseFilename=GORU-WEB-Setup
SetupIconFile=
ArchitecturesInstallIn64BitMode=x64
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
PrivilegesRequired=admin

[Files]
Source: "..\..\..\publish\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{group}\GORU WEB"; Filename: "{app}\{#MyAppExeName}"
Name: "{autodesktop}\GORU WEB"; Filename: "{app}\{#MyAppExeName}"; Tasks: desktopicon

[Tasks]
Name: "desktopicon"; Description: "Create a desktop shortcut"; GroupDescription: "Additional shortcuts:"

[Run]
Filename: "{app}\MicrosoftEdgeWebView2Setup.exe"; Parameters: "/silent /install"; StatusMsg: "Installing Chromium browser runtime…"; Flags: waituntilterminated
Filename: "{app}\{#MyAppExeName}"; Description: "Launch GORU WEB"; Flags: postinstall nowait skipifsilent
