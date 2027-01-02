package io.github.theword.queqiao.core.platform;

import io.github.theword.queqiao.core.command.dynamic.DynamicCommandDefinition;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** 在平台线程提交前检查 canCommit，执行时检查 isActive。 */
public interface DynamicCommandSync {
    PlatformResult<Void> syncDynamicCommands(List<DynamicCommandDefinition> definitions,
            BooleanSupplier canCommit, Predicate<DynamicCommandDefinition> isActive);
}
