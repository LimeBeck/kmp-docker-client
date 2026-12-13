param(
    [switch]$Docker,
    [string]$Endpoint = 'npipe:////./pipe/docker_engine'
)
$ErrorActionPreference = 'Stop'
$root = Resolve-Path (Join-Path $PSScriptRoot '..')
Push-Location $root
$previousDockerHost = $env:DOCKER_HOST
$previousContainer = $env:KMP_DESKTOP_CONTAINER
$fixture = $null
$container = $null
$ready = Join-Path ([IO.Path]::GetTempPath()) ('kmp-pipe-' + [guid]::NewGuid().ToString('N'))
try {
    if ($Docker) {
        # The CLI fixture and all three SDK runtimes use the same explicit endpoint.
        & docker --host $Endpoint pull alpine:3.21
        if ($LASTEXITCODE -ne 0) { throw 'Fixture image pull failed' }
        $container = & docker --host $Endpoint create --tty --network none --label kmp.desktop-sdk-test=true alpine:3.21 sh -c "printf 'spike-ready\n'; exec sleep 600"
        if ($LASTEXITCODE -ne 0) { throw 'Fixture creation failed' }
        $container = $container.Trim()
        & docker --host $Endpoint start $container
        if ($LASTEXITCODE -ne 0) { throw 'Fixture start failed' }
    } else {
        $name = 'kmp-sdk-' + [guid]::NewGuid().ToString('N')
        $Endpoint = 'npipe:////./pipe/' + $name
        $fixtureArgs = @('-u', ('"' + (Join-Path $PSScriptRoot 'desktop-fixture.py') + '"'), $Endpoint, ('"' + $ready + '"'))
        $fixture = Start-Process python -ArgumentList $fixtureArgs -PassThru -NoNewWindow
        $deadline = [DateTime]::UtcNow.AddSeconds(10)
        while (!(Test-Path $ready)) {
            if ($fixture.HasExited -or [DateTime]::UtcNow -gt $deadline) { throw 'Named-pipe fixture did not start' }
            Start-Sleep -Milliseconds 50
        }
        $container = 'a' * 64
    }
    $env:DOCKER_HOST = $Endpoint
    $env:KMP_DESKTOP_CONTAINER = $container
    & ./gradlew.bat -PdesktopTests :lib:jvmTest --tests '*DesktopTransportTest*' :lib:mingwX64Test --tests '*DesktopTransportTest*' :lib:jsNodeTest --tests '*DesktopTransportTest*' --console=plain --warning-mode=fail --max-workers=2
    if ($LASTEXITCODE -ne 0) { throw 'SDK desktop smoke failed' }
    if ($fixture) {
        $deadline = [DateTime]::UtcNow.AddSeconds(10)
        while ((Get-Content $ready -Raw) -ne '63') {
            if ($fixture.HasExited -or [DateTime]::UtcNow -gt $deadline) { throw 'Named-pipe fixture did not confirm all 63 requests/disconnects' }
            Start-Sleep -Milliseconds 50
        }
    }
} finally {
    $env:DOCKER_HOST = $previousDockerHost
    $env:KMP_DESKTOP_CONTAINER = $previousContainer
    if ($Docker -and $container -and $container -match '^[a-f0-9]{64}$') {
        & docker --host $Endpoint rm --force $container
        if ($LASTEXITCODE -ne 0) { Write-Error "Could not remove disposable fixture $container" }
    }
    if ($fixture -and !$fixture.HasExited) { Stop-Process -Id $fixture.Id }
    if (Test-Path $ready) { Remove-Item $ready }
    Pop-Location
}
