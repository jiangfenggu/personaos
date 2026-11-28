param([Parameter(ValueFromRemainingArguments = $true)][string[]]$GatewayArguments)
& python (Join-Path $PSScriptRoot 'main.py') @GatewayArguments
exit $LASTEXITCODE
