package dev.heliosares.auxprotect.utils.yaml;

import org.yaml.snakeyaml.error.Mark;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.reader.ReaderException;

import java.io.IOException;
import java.util.List;
import java.util.regex.Pattern;

/**
 * A YAML file that cannot be parsed, described without any text from the file.
 *
 * <p>The broken line may hold a password, so neither the message nor a cause repeats what is written there.
 */
public class ConfigSyntaxException extends IOException {
    private static final String UNKNOWN = "this cannot be read as YAML";
    /**
     * The parser's own phrases; what it appends to some of them comes from the file and is left out.
     */
    private static final List<String> PHRASES = List.of("could not find expected ':'", "mapping values are not allowed here",
            "mapping keys are not allowed here", "sequence entries are not allowed here", "found unexpected end of stream",
            "found unexpected document separator", "found unknown escape character", "found undefined alias",
            "found undefined tag handle", "found duplicate key", "found duplicate anchor", "unexpected character found",
            "expected a comment or a line break", "expected chomping or indentation indicators", "expected the node content");
    /**
     * A complaint about the order of tokens, which names their kinds but never their text.
     */
    private static final Pattern TOKENS = Pattern.compile("expected [a-z ',\\]}<>]+, but (?:found|got) '?(?:<[a-z ]+>|[-,\\]}\\[{:?])'?");

    private final int line;
    private final String problem;

    ConfigSyntaxException(String fileName, int line, String problem) {
        super(fileName + " has a syntax error on line " + line + ": " + problem);
        this.line = line;
        this.problem = problem;
    }

    static ConfigSyntaxException of(String fileName, String text, YAMLException e) {
        if (e instanceof MarkedYAMLException marked) {
            Mark mark = marked.getProblemMark() != null ? marked.getProblemMark() : marked.getContextMark();
            return new ConfigSyntaxException(fileName, mark == null ? 1 : mark.getLine() + 1, withoutFileText(marked.getProblem()));
        }
        if (e instanceof ReaderException reader) {
            int end = Math.min(reader.getPosition(), text.length());
            int line = 1 + (int) text.substring(0, end).chars().filter(c -> c == '\n').count();
            return new ConfigSyntaxException(fileName, line, "special characters are not allowed");
        }
        return new ConfigSyntaxException(fileName, 1, UNKNOWN);
    }

    /**
     * Keeps the parser's description only as far as it cannot repeat the file.
     */
    static String withoutFileText(String problem) {
        if (problem == null || problem.isBlank()) return UNKNOWN;
        if (problem.startsWith("found character")) {
            return problem.contains("(TAB)") ? "found a tab where only spaces are allowed" : "found a character that cannot start a value";
        }
        if (TOKENS.matcher(problem).matches()) return problem;
        return PHRASES.stream().filter(problem::startsWith).findFirst().orElse(UNKNOWN);
    }

    public int getLine() {
        return line;
    }

    /**
     * What the parser found wrong, without any text from the file.
     */
    public String getProblem() {
        return problem;
    }
}
