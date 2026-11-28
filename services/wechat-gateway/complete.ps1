Register-ArgumentCompleter -CommandName 'personaos-wechat-gateway.ps1' -ParameterName GatewayArguments -ScriptBlock {
    param($commandName, $parameterName, $wordToComplete, $commandAst, $fakeBoundParameters)
    @('check', 'serve', 'status', 'events', '--config', '--after', '--version', '--help') |
        Where-Object { $_ -like "$wordToComplete*" } |
        ForEach-Object { [System.Management.Automation.CompletionResult]::new($_, $_, 'ParameterValue', $_) }
}
