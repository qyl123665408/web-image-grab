$ErrorActionPreference = 'Stop'

# ==== 按本机情况修改下面两行（Android SDK 与 JDK 的安装位置）====
$sdk = 'E:\AndroidBuild\sdk'
$jdk = 'E:\develop\jdk-25.02'
# ============================================================

$proj = $PSScriptRoot                                     # 本文件所在目录（含 AndroidManifest.xml / res / assets / src）
$out = Join-Path (Split-Path -Parent $proj) 'out'         # 编译产物放在仓库根目录的 out/
$ksDir = Join-Path (Split-Path -Parent $proj) 'keystore'  # 签名密钥放在仓库根目录的 keystore/（已在 .gitignore 中忽略，请勿提交）
$ks = Join-Path $ksDir 'imagegrab-release.jks'

$bt = "$sdk\build-tools\35.0.1"
$androidJar = "$sdk\platforms\android-35\android.jar"
$java = "$jdk\bin\java.exe"
$javac = "$jdk\bin\javac.exe"
$keytool = "$jdk\bin\keytool.exe"

Remove-Item $out -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $out, "$out\classes", "$out\dex", "$out\gen", $ksDir | Out-Null

Write-Host '[1/7] aapt2 compile'
& "$bt\aapt2.exe" compile --dir "$proj\res" -o "$out\res.zip"
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }

Write-Host '[2/7] aapt2 link'
& "$bt\aapt2.exe" link -o "$out\base.apk" -I $androidJar --manifest "$proj\AndroidManifest.xml" -A "$proj\assets" --java "$out\gen" "$out\res.zip"
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

Write-Host '[3/7] javac'
$srcs = @()
$srcs += (Get-ChildItem "$proj\src" -Recurse -Filter *.java | ForEach-Object { $_.FullName })
$srcs += (Get-ChildItem "$out\gen" -Recurse -Filter *.java | ForEach-Object { $_.FullName })
& $javac --release 11 -encoding UTF-8 -classpath $androidJar -d "$out\classes" @srcs
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

Write-Host '[4/7] d8 dex'
$classFiles = @(Get-ChildItem "$out\classes" -Recurse -Filter *.class | ForEach-Object { $_.FullName })
& $java -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib $androidJar --output "$out\dex" @classFiles
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

Write-Host '[5/7] add classes.dex'
Copy-Item "$out\base.apk" "$out\unaligned.apk"
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open("$out\unaligned.apk", 'Update')
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$out\dex\classes.dex", 'classes.dex', 'Optimal') | Out-Null
$zip.Dispose()

Write-Host '[6/7] zipalign + sign'
& "$bt\zipalign.exe" -f -p 4 "$out\unaligned.apk" "$out\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

if (-not (Test-Path $ks)) {
    Write-Host 'keystore not found, generating a new one (NOTE: updates must be signed with the same key!)'
    & $keytool -genkeypair -keystore $ks -alias imagegrab -keyalg RSA -keysize 2048 -validity 10000 -storepass android123 -keypass android123 -dname 'CN=ImageGrab, OU=Doubao, O=Doubao, C=CN' 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'keytool failed' }
}
& $java -cp "$bt\lib\apksigner.jar" com.android.apksigner.ApkSignerTool sign --ks $ks --ks-pass pass:android123 --key-pass pass:android123 --out "$out\WebImageGrab.apk" "$out\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'apksigner sign failed' }

Write-Host '[7/7] verify'
& $java -cp "$bt\lib\apksigner.jar" com.android.apksigner.ApkSignerTool verify --print-certs "$out\WebImageGrab.apk"
if ($LASTEXITCODE -ne 0) { throw 'apksigner verify failed' }
& "$bt\aapt2.exe" dump badging "$out\WebImageGrab.apk" | Select-Object -First 6
Get-Item "$out\WebImageGrab.apk" | Select-Object FullName, @{n = 'SizeKB'; e = { [math]::Round($_.Length / 1KB, 1) } } | Format-List