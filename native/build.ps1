# Rebuilds app/src/main/jniLibs from TinyASR. Only needed when TinyASR or tinyasr_jni.c changes.
# Needs git, Rust with both Android targets, and an Android NDK:
#   rustup target add aarch64-linux-android x86_64-linux-android
param(
    [string]$Ndk = $env:ANDROID_NDK_HOME,
    [string]$Cargo = "cargo",
    [string]$Source = (Join-Path $env:TEMP "voiceflow-tinyasr")
)
$ErrorActionPreference = "Stop"
# Keep in step with tinyAsrCommit in app/build.gradle.kts.
$commit = "82df8aaa266baacd80f54f80459028dd24e55b31"
if (-not $Ndk) { throw "Pass -Ndk or set ANDROID_NDK_HOME" }

function Invoke-Tool([string]$Program, [string[]]$Arguments) {
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Program failed with exit code $LASTEXITCODE" }
}

if (-not (Test-Path (Join-Path $Source ".git"))) {
    # Sparse and blobless: the full repository is over 1 GB of speech packs.
    Invoke-Tool git @("clone", "--quiet", "--filter=blob:none", "--sparse", "--no-checkout",
        "https://github.com/dkaraush/tinyasr.git", $Source)
    Invoke-Tool git @("-C", $Source, "sparse-checkout", "set", "src", "include")
}
Invoke-Tool git @("-C", $Source, "checkout", "--quiet", $commit)

$clang = Join-Path $Ndk "toolchains/llvm/prebuilt/windows-x86_64/bin/clang.exe"
$output = Join-Path $PSScriptRoot "../app/src/main/jniLibs"
$targets = @{ "arm64-v8a" = "aarch64-linux-android"; "x86_64" = "x86_64-linux-android" }
foreach ($abi in $targets.Keys) {
    $target = $targets[$abi]
    Invoke-Tool $Cargo @("build", "--release", "--quiet", "--features", "c-api", "--target", $target,
        "--manifest-path", (Join-Path $Source "Cargo.toml"))
    New-Item -ItemType Directory -Force (Join-Path $output $abi) | Out-Null
    Invoke-Tool $clang @("--target=${target}33", "-shared", "-O2", "-Wall", "-Wextra", "-Werror", "-fvisibility=hidden",
        "-I", (Join-Path $Source "include"), (Join-Path $PSScriptRoot "tinyasr_jni.c"),
        (Join-Path $Source "target/$target/release/libtinyasr.a"),
        "-landroid", "-llog", "-lm", "-ldl", "-Wl,--gc-sections", "-Wl,--exclude-libs,ALL", "-Wl,--no-undefined",
        "-Wl,-z,max-page-size=16384", "-s", "-o", (Join-Path $output "$abi/libvoiceflow_asr.so"))
}
Get-ChildItem $output -Recurse -Filter *.so | Select-Object FullName, Length
