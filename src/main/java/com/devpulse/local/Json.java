package com.devpulse.local;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Small JSON codec used by the JDK-only launcher. Spring uses Jackson. */
public final class Json {
    private Json() {
    }

    public static Object parse(String input) {
        Parser parser = new Parser(input);
        Object value = parser.value(0);
        parser.whitespace();
        if (parser.position != input.length()) {
            throw new IllegalArgumentException("Unexpected data after JSON value.");
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> object(Object value) {
        if (!(value instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("Expected a JSON object.");
        }
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> array(Object value) {
        if (!(value instanceof List<?>)) {
            throw new IllegalArgumentException("Expected a JSON array.");
        }
        return (List<Object>) value;
    }

    public static String text(Map<String, Object> object, String key) {
        Object value = object.get(key);
        return value == null ? "" : value.toString();
    }

    public static String stringify(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof String text) {
            StringBuilder result = new StringBuilder("\"");
            for (char character : text.toCharArray()) {
                switch (character) {
                    case '"' -> result.append("\\\"");
                    case '\\' -> result.append("\\\\");
                    case '\n' -> result.append("\\n");
                    case '\r' -> result.append("\\r");
                    case '\t' -> result.append("\\t");
                    default -> {
                        if (character < 32) {
                            result.append(String.format("\\u%04x", (int) character));
                        } else {
                            result.append(character);
                        }
                    }
                }
            }
            return result.append('"').toString();
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value.toString();
        }
        if (value instanceof Map<?, ?> map) {
            List<String> entries = new ArrayList<>();
            map.forEach((key, item) -> entries.add(stringify(key.toString()) + ":" + stringify(item)));
            return "{" + String.join(",", entries) + "}";
        }
        if (value instanceof Iterable<?> list) {
            List<String> items = new ArrayList<>();
            list.forEach(item -> items.add(stringify(item)));
            return "[" + String.join(",", items) + "]";
        }
        throw new IllegalArgumentException("Unsupported JSON value type.");
    }

    private static final class Parser {
        private final String input;
        private int position;

        private Parser(String input) {
            if (input.length() > 16 * 1024 * 1024) {
                throw new IllegalArgumentException("JSON document exceeds the size limit.");
            }
            this.input = input;
        }

        private void whitespace() {
            while (position < input.length() && " \r\n\t".indexOf(input.charAt(position)) >= 0) {
                position++;
            }
        }

        private Object value(int depth) {
            whitespace();
            if (depth > 40 || position >= input.length()) {
                throw new IllegalArgumentException("Invalid JSON nesting or incomplete value.");
            }
            char character = input.charAt(position);
            if (character == '"') {
                return string();
            }
            if (character == '{') {
                position++;
                Map<String, Object> result = new LinkedHashMap<>();
                whitespace();
                if (take('}')) {
                    return result;
                }
                do {
                    whitespace();
                    String key = string();
                    whitespace();
                    require(':');
                    if (result.containsKey(key)) {
                        throw new IllegalArgumentException("Duplicate JSON key.");
                    }
                    result.put(key, value(depth + 1));
                    whitespace();
                } while (take(','));
                require('}');
                return result;
            }
            if (character == '[') {
                position++;
                List<Object> result = new ArrayList<>();
                whitespace();
                if (take(']')) {
                    return result;
                }
                do {
                    result.add(value(depth + 1));
                    whitespace();
                } while (take(','));
                require(']');
                return result;
            }
            for (String literal : List.of("true", "false", "null")) {
                if (input.startsWith(literal, position)) {
                    position += literal.length();
                    return literal.equals("null") ? null : Boolean.valueOf(literal);
                }
            }
            int start = position;
            while (position < input.length() && "0123456789+-.eE".indexOf(input.charAt(position)) >= 0) {
                position++;
            }
            String number = input.substring(start, position);
            if (!number.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")) {
                throw new IllegalArgumentException("Invalid JSON value.");
            }
            return new java.math.BigDecimal(number);
        }

        private String string() {
            require('"');
            StringBuilder result = new StringBuilder();
            while (position < input.length()) {
                char character = input.charAt(position++);
                if (character == '"') {
                    return result.toString();
                }
                if (character < 32) {
                    throw new IllegalArgumentException("Unescaped control character in JSON.");
                }
                if (character == '\\') {
                    if (position >= input.length()) {
                        break;
                    }
                    char escape = input.charAt(position++);
                    switch (escape) {
                        case '"', '\\', '/' -> result.append(escape);
                        case 'n' -> result.append('\n');
                        case 'r' -> result.append('\r');
                        case 't' -> result.append('\t');
                        case 'b' -> result.append('\b');
                        case 'f' -> result.append('\f');
                        case 'u' -> {
                            if (position + 4 > input.length()) {
                                throw new IllegalArgumentException("Incomplete Unicode escape.");
                            }
                            result.append((char) Integer.parseInt(input.substring(position, position + 4), 16));
                            position += 4;
                        }
                        default -> throw new IllegalArgumentException("Invalid JSON escape.");
                    }
                } else {
                    result.append(character);
                }
            }
            throw new IllegalArgumentException("Unterminated JSON string.");
        }

        private boolean take(char expected) {
            if (position < input.length() && input.charAt(position) == expected) {
                position++;
                return true;
            }
            return false;
        }

        private void require(char expected) {
            if (!take(expected)) {
                throw new IllegalArgumentException("Unexpected JSON character.");
            }
        }
    }
}
