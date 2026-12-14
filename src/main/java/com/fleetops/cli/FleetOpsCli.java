package com.fleetops.cli;

import com.fleetops.app.AppContext;
import com.fleetops.eval.EvalMain;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Spec;

/**
 * Entry point and root command of the FleetOps command-line interface.
 *
 * <p>Subcommands are registered in {@link #commandLine(Supplier)}. The {@link AppContext} is passed
 * as a supplier so tests can inject a configuration without touching the real environment.
 */
@Command(
        name = "fleetops",
        mixinStandardHelpOptions = true,
        version = "FleetOps 0.1.0",
        description = "FleetOps - LLM-driven multi-robot rescue mission control (command line).")
public final class FleetOpsCli implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        spec.commandLine().usage(spec.commandLine().getOut());
    }

    /** Builds the full command tree, reading approvals from the real standard input. */
    public static CommandLine commandLine(Supplier<AppContext> contextSupplier) {
        return commandLine(contextSupplier, System.in);
    }

    /** @param in where {@code run} reads the operator's answer to "Launch this mission?" */
    public static CommandLine commandLine(Supplier<AppContext> contextSupplier, InputStream in) {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        CommandLine cli = new CommandLine(new FleetOpsCli());
        cli.addSubcommand(new ConfigCommand(contextSupplier));
        cli.addSubcommand(new ScanCommand(contextSupplier));
        cli.addSubcommand(new IncidentsCommand(contextSupplier));
        cli.addSubcommand(new ShowCommand(contextSupplier));
        cli.addSubcommand(new RunCommand(contextSupplier, reader));
        cli.addSubcommand(new AgentCommand(contextSupplier, reader));
        cli.addSubcommand(new ResetCommand(contextSupplier, reader));
        return cli;
    }

    public static void main(String[] args) {
        if (args.length == 1 && args[0].equals(EvalMain.OPTION)) {
            System.exit(EvalMain.run());
        }
        System.exit(commandLine(AppContext::fromEnvironment).execute(args));
    }
}
