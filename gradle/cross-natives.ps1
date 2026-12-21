# Optional Windows x64 cross-build. Run with pwsh -File in a separate process.
param([string]$Zig = 'zig.exe')
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path -Parent $PSScriptRoot)
if (Test-Path '.gradle/tools/cargo/bin/cargo.exe') {
    $env:CARGO_HOME = "$PWD\.gradle\tools\cargo"
    $env:RUSTUP_HOME = "$PWD\.gradle\tools\rustup"
    $env:Path = "$env:CARGO_HOME\bin;$env:Path"
}
if ((& $Zig version) -ne '0.15.2') { throw 'This script requires Zig 0.15.2' }
$env:RUSTFLAGS = $null
$env:ZIG_GLOBAL_CACHE_DIR = "$PWD\build\zig-cache"
$work = "$PWD\build\cross-kvn"
$env:SDKROOT = "$work\darwin"
$darwin = "$env:SDKROOT\usr\lib"
New-Item -ItemType Directory -Force $darwin | Out-Null

# libc and libm are provided by libSystem on Darwin.
$stubs = Join-Path (Split-Path (Get-Command $Zig).Source) 'lib/libc/darwin'
Copy-Item -LiteralPath "$stubs\SDKSettings.json" -Destination $env:SDKROOT
foreach ($lib in 'libSystem', 'libc', 'libm') {
    Copy-Item -LiteralPath "$stubs\libSystem.tbd" -Destination "$darwin\$lib.tbd"
}
$hostFlags = @()
if ((rustc -vV) -match 'host: x86_64-pc-windows-gnu') {
    $hostFlags = @('-Clinker=rust-lld.exe', '-Clinker-flavor=ld.lld', '-Clink-self-contained=yes')
}
rustc @hostFlags gradle/darwin-linker.rs -o "$work\darwin.exe"
if ($LASTEXITCODE) { throw 'Cannot prepare Darwin linker' }
Set-Content -Encoding ascii -Path "$work\sample.c" -Value 'int probe(void) { return 0; }'

foreach ($arch in 'x86_64', 'aarch64') {
    # Ask Zig for its glibc 2.17 link inputs. rust-lld preserves Rust's linker
    # flags, including --fix-cortex-a53-843419, which zig cc cannot forward.
    $syslib = "$work\glibc-$arch"
    New-Item -ItemType Directory -Force $syslib | Out-Null
    $trace = & $Zig cc -target "$arch-linux-gnu.2.17" -O3 -v -lgcc_s -shared -o "$work\$arch.so" "$work\sample.c" 2>&1
    if ($LASTEXITCODE) { throw "Cannot prepare glibc for $arch" }
    $link = "$($trace[-1])"
    foreach ($lib in 'libunwind.a', 'libc_nonshared.a', 'libcompiler_rt.a', 'libc.so.6') {
        $pattern = '(build[\\/]zig-cache[\\/]o[\\/][a-f0-9]+[\\/]' + [regex]::Escape($lib) + ')'
        if ($link -notmatch $pattern) { throw "Cannot locate $lib in Zig linker trace" }
        $path = $Matches[1]
        if ($lib -eq 'libc.so.6') {
            Get-ChildItem (Split-Path $path) -Filter 'lib*.so.*' | ForEach-Object {
                Copy-Item -LiteralPath $_.FullName -Destination "$syslib\$($_.BaseName)"
            }
        } elseif ($lib -eq 'libunwind.a') {
            # Zig supplies the GCC unwinder ABI through LLVM libunwind.
            Copy-Item -LiteralPath $path -Destination "$syslib\libgcc_s.a"
        } else {
            Copy-Item -LiteralPath $path -Destination $syslib
        }
    }
    $flags = @()
    if ($arch -eq 'aarch64') {
        # LLVM 23 on a Windows GNU host stalls vectorizing this crate at -O3.
        $flags = @('-Copt-level=2', '-Cno-vectorize-loops', '-Cno-vectorize-slp')
    }
    foreach ($os in 'linux', 'macos') {
        if ($os -eq 'linux') {
            $target = "$arch-unknown-linux-gnu"
            $library = 'libkvn_native.so'
            $linker = @('-Clinker=rust-lld.exe', '-Clinker-flavor=ld.lld', '-L', "native=$syslib",
                '-Clink-arg=-lld', '-Clink-arg=-lc_nonshared', '-Clink-arg=-lcompiler_rt',
                '-Clink-arg=-z', '-Clink-arg=defs')
        } else {
            $target = "$arch-apple-darwin"
            $library = 'libkvn_native.dylib'
            $linker = @("-Clinker=$work\darwin.exe", '-Clinker-flavor=ld64.lld',
                '-Clink-arg=-install_name', '-Clink-arg=@rpath/libkvn_native.dylib')
        }
        cargo rustc --lib --manifest-path native/Cargo.toml --release --locked --target $target --target-dir "$work\target" -- @flags @linker
        if ($LASTEXITCODE) { throw "Failed to build $target" }
        $stage = "$PWD\build\extra-natives\$os-$arch"
        New-Item -ItemType Directory -Force $stage | Out-Null
        Copy-Item -LiteralPath "$work\target\$target\release\$library" -Destination $stage
    }
}
