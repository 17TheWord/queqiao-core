package io.github.theword.queqiao.core.command.dynamic;

import io.github.theword.queqiao.core.command.ArgumentSpec;
import io.github.theword.queqiao.core.command.ArgumentType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Brigadier-compatible validation for platforms exposing split command arguments.
 * The original whitespace and completion replacement range may be unavailable.
 */
public final class DynamicCommandArguments {

    private DynamicCommandArguments() {
    }

    public static boolean isValidInvocation(DynamicCommandDefinition definition, String[] args) {
        if (definition == null || args == null || args.length == 0
                || !definition.getName().equals(args[0])) {
            return false;
        }
        DynamicCommandNode node = definition.getRoot();
        int index = 1;
        while (!node.getChildren().isEmpty()) {
            if (index >= args.length) return false;
            node = findChild(node, args[index++]);
            if (node == null) return false;
        }
        for (ArgumentSpec argument : node.getArguments()) {
            index = consume(argument.getType(), args, index, args.length);
            if (index < 0) return false;
        }
        return index == args.length;
    }

    /**
     * Complete the last token of a split invocation. Multi-token unfinished
     * quoted/greedy arguments cannot be safely replaced by token-only platforms.
     * Callers check command visibility and permission before completing.
     */
    public static List<String> completeArguments(DynamicCommandDefinition definition, String[] args) {
        if (definition == null || args == null || args.length < 2
                || !definition.getName().equals(args[0])) {
            return Collections.emptyList();
        }
        DynamicCommandNode node = definition.getRoot();
        int index = 1;
        int limit = args.length - 1;
        while (index < limit && !node.getChildren().isEmpty()) {
            node = findChild(node, args[index++]);
            if (node == null) return Collections.emptyList();
        }
        int consumed = 0;
        while (index < limit) {
            if (consumed >= node.getArguments().size()) return Collections.emptyList();
            ArgumentType type = node.getArguments().get(consumed++).getType();
            if (type == ArgumentType.GREEDY_STRING) return Collections.emptyList();
            index = consume(type, args, index, limit);
            if (index < 0) return Collections.emptyList();
        }
        String prefix = args[limit];
        if (!node.getChildren().isEmpty()) {
            List<String> result = new ArrayList<>();
            for (DynamicCommandNode child : node.getChildren()) {
                if (matches(child.getName(), prefix)) result.add(child.getName());
            }
            return result;
        }
        if (consumed >= node.getArguments().size()) return Collections.emptyList();
        return suggest(node.getArguments().get(consumed), prefix);
    }

    /** Candidate strings represent argument values. Quote STRING values when necessary. */
    public static List<String> suggest(ArgumentSpec argument, String prefix) {
        if (prefix == null) return Collections.emptyList();
        ArgumentType type = argument.getType();
        char quote = type == ArgumentType.STRING && !prefix.isEmpty() && isQuote(prefix.charAt(0))
                ? prefix.charAt(0) : 0;
        String valuePrefix = quote == 0 ? prefix : readQuotedPrefix(prefix, quote);
        if (valuePrefix == null) return Collections.emptyList();
        List<String> result = new ArrayList<>();
        for (String candidate : argument.getSuggestions()) {
            if (!matches(candidate, valuePrefix)) continue;
            if (type == ArgumentType.WORD) {
                if (isWord(candidate)) result.add(candidate);
            } else if (type == ArgumentType.STRING) {
                result.add(quote != 0 || !isWord(candidate)
                        ? quote(candidate, quote == 0 ? '"' : quote) : candidate);
            } else if (!candidate.isEmpty()) {
                result.add(candidate);
            }
        }
        return result;
    }

    private static int consume(ArgumentType type, String[] args, int index, int limit) {
        if (index >= limit || args[index].isEmpty()) return -1;
        if (type == ArgumentType.GREEDY_STRING) return limit;
        String token = args[index];
        if (type != ArgumentType.STRING || !isQuote(token.charAt(0))) {
            return isWord(token) ? index + 1 : -1;
        }
        char quote = token.charAt(0);
        for (int i = index; i < limit; i++) {
            String part = args[i];
            boolean escaped = false;
            for (int j = i == index ? 1 : 0; j < part.length(); j++) {
                char c = part.charAt(j);
                if (escaped) {
                    if (c != quote && c != '\\') return -1;
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == quote) {
                    return j == part.length() - 1 ? i + 1 : -1;
                }
            }
            if (escaped) return -1;
        }
        return -1;
    }

    private static boolean isWord(String value) {
        if (value.isEmpty()) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z'
                    || c >= '0' && c <= '9' || c == '_' || c == '-' || c == '.' || c == '+')) {
                return false;
            }
        }
        return true;
    }

    private static boolean isQuote(char c) {
        return c == '"' || c == '\'';
    }

    private static String readQuotedPrefix(String prefix, char quote) {
        StringBuilder value = new StringBuilder();
        boolean escaped = false;
        for (int i = 1; i < prefix.length(); i++) {
            char c = prefix.charAt(i);
            if (escaped) {
                if (c != quote && c != '\\') return null;
                value.append(c);
                escaped = false;
            } else if (c == '\\') {
                escaped = true;
            } else if (c == quote) {
                return null;
            } else {
                value.append(c);
            }
        }
        return escaped ? null : value.toString();
    }

    private static String quote(String value, char quote) {
        StringBuilder result = new StringBuilder().append(quote);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == quote || c == '\\') result.append('\\');
            result.append(c);
        }
        return result.append(quote).toString();
    }

    private static boolean matches(String value, String prefix) {
        return value.toLowerCase(Locale.ROOT).startsWith(prefix.toLowerCase(Locale.ROOT));
    }

    private static DynamicCommandNode findChild(DynamicCommandNode node, String name) {
        for (DynamicCommandNode child : node.getChildren()) {
            if (child.getName().equals(name)) return child;
        }
        return null;
    }
}
