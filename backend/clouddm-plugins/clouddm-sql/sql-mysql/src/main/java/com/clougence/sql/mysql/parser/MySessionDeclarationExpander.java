/*
 * Copyright 2026 杭州开云集致科技有限公司
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.clougence.sql.mysql.parser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.Lexer;
import org.antlr.v4.runtime.Token;

import com.clougence.clouddm.sdk.execute.unit.SqlExecutionPlanException;
import com.clougence.clouddm.sdk.sql.parser.SqlSessionExpansion;
import com.clougence.sql.mysql.parser.antlr.MySqlLexer;

/**
 * Token-level rewrite of group-leading {@code SET @x = <literal>} declarations: the declarations are
 * removed and every later use of the variable is replaced by its literal text. Anything that is not a
 * plain literal, a non-leading SET, a re-assigned or undeclared variable is rejected instead of guessed.
 */
public final class MySessionDeclarationExpander {

    private static final Set<Integer> NUMBERS = Set.of(MySqlLexer.DECIMAL_LITERAL, MySqlLexer.ZERO_DECIMAL, MySqlLexer.ONE_DECIMAL,
        MySqlLexer.TWO_DECIMAL, MySqlLexer.REAL_LITERAL);
    private static final Set<Integer> SIMPLE_LITERALS = Set.of(MySqlLexer.STRING_LITERAL, MySqlLexer.HEXADECIMAL_LITERAL,
        MySqlLexer.BIT_STRING, MySqlLexer.NULL_LITERAL, MySqlLexer.TRUE, MySqlLexer.FALSE);

    private final MyDslProvider provider;

    public MySessionDeclarationExpander(MyDslProvider provider) {
        this.provider = provider;
    }

    public SqlSessionExpansion expand(String sql) {
        if (sql == null || sql.indexOf('@') < 0) {
            return SqlSessionExpansion.unchanged(sql);
        }
        List<Token> tokens = lex(sql);
        if (tokens == null) {
            return SqlSessionExpansion.unchanged(sql);
        }
        List<List<Token>> statements = split(tokens);

        SqlSessionExpansion result = new SqlSessionExpansion();
        Map<String, String> literals = new LinkedHashMap<>();
        List<int[]> removals = new ArrayList<>();
        List<Object[]> replacements = new ArrayList<>();
        for (int i = 0; i < statements.size(); i++) {
            List<Token> statement = statements.get(i);
            if (isDeclaration(statement)) {
                // A declaration expands from the point it appears: everything before it keeps its own
                // scope, and the removed statement leaves no gap in the order. Declarations inside a
                // BEGIN...END body are program code, not session declarations, and stay untouched.
                if (inProgramBody(statements, i, 0)) {
                    continue;
                }
                parseDeclaration(sql, statement, i + 1, literals, result);
                removals.add(removalRange(sql, statement));
                continue;
            }
            for (int j = 0; j < statement.size(); j++) {
                Token token = statement.get(j);
                if (inProgramBody(statements, i, j)) {
                    // Routine bodies keep their own scope: their variables are neither declarations we
                    // can hoist nor references we may rewrite.
                    continue;
                }
                if (token.getType() != MySqlLexer.LOCAL_ID) {
                    continue;
                }
                String literal = literals.get(normalize(token.getText()));
                if (literal == null) {
                    throw reject(sql, "UNDECLARED_VARIABLE", i + 1, token);
                }
                if (j + 1 < statement.size() && statement.get(j + 1).getType() == MySqlLexer.VAR_ASSIGN) {
                    throw reject(sql, "VARIABLE_REASSIGNED", i + 1, token);
                }
                replacements.add(new Object[] { token.getStartIndex(), token.getStopIndex() + 1, literal });
            }
        }
        if (result.getDeclarations().isEmpty()) {
            return SqlSessionExpansion.unchanged(sql);
        }

        StringBuilder out = new StringBuilder(sql.length());
        int cursor = 0;
        int removalIdx = 0;
        int replacementIdx = 0;
        while (removalIdx < removals.size() || replacementIdx < replacements.size()) {
            boolean takeRemoval = replacementIdx >= replacements.size()
                                  || (removalIdx < removals.size() && removals.get(removalIdx)[0] < (int) replacements.get(replacementIdx)[0]);
            int start;
            int end;
            String text;
            if (takeRemoval) {
                int[] range = removals.get(removalIdx++);
                start = range[0];
                end = range[1];
                text = "";
            } else {
                Object[] range = replacements.get(replacementIdx++);
                start = (int) range[0];
                end = (int) range[1];
                text = (String) range[2];
            }
            out.append(sql, cursor, start).append(text);
            cursor = end;
        }
        out.append(sql, cursor, sql.length());
        String expanded = out.toString().stripLeading();

        List<Token> check = lex(expanded);
        if (check == null || check.isEmpty()) {
            throw new SqlExecutionPlanException(check == null ? "EXPANSION_SELF_CHECK" : "EMPTY_AFTER_EXPANSION", 0, 0, 0);
        }
        for (Token token : check) {
            if (token.getType() == MySqlLexer.LOCAL_ID) {
                throw reject(sql, "EXPANSION_SELF_CHECK", 0, token);
            }
        }
        result.setSql(expanded);
        return result;
    }

    private List<Token> lex(String sql) {
        Lexer lexer = this.provider.createLexer(CharStreams.fromString(sql));
        List<Token> tokens = new ArrayList<>();
        for (Token token = lexer.nextToken(); token.getType() != Token.EOF; token = lexer.nextToken()) {
            if (token.getChannel() == MySqlLexer.ERRORCHANNEL) {
                return null;
            }
            if (token.getChannel() == Token.DEFAULT_CHANNEL) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    private static List<List<Token>> split(List<Token> tokens) {
        List<List<Token>> statements = new ArrayList<>();
        List<Token> current = new ArrayList<>();
        for (Token token : tokens) {
            current.add(token);
            if (token.getType() == MySqlLexer.SEMI) {
                statements.add(current);
                current = new ArrayList<>();
            }
        }
        if (!current.isEmpty()) {
            statements.add(current);
        }
        return statements;
    }

    private static boolean isDeclaration(List<Token> statement) {
        return statement.size() >= 2 && statement.get(0).getType() == MySqlLexer.SET && statement.get(1).getType() == MySqlLexer.LOCAL_ID;
    }

    private static void parseDeclaration(String sql, List<Token> statement, int order, Map<String, String> literals, SqlSessionExpansion result) {
        int idx = 1;
        int size = statement.size();
        while (true) {
            Token variable = at(statement, idx);
            if (variable == null || variable.getType() != MySqlLexer.LOCAL_ID) {
                throw reject(sql, "NON_LITERAL_DECLARATION", order, variable == null ? statement.get(0) : variable);
            }
            Token assign = at(statement, idx + 1);
            if (assign == null || (assign.getType() != MySqlLexer.EQUAL_SYMBOL && assign.getType() != MySqlLexer.VAR_ASSIGN)) {
                throw reject(sql, "NON_LITERAL_DECLARATION", order, variable);
            }
            Token first = at(statement, idx + 2);
            if (first == null) {
                throw reject(sql, "NON_LITERAL_DECLARATION", order, assign);
            }
            Token last = first;
            idx += 3;
            if (first.getType() == MySqlLexer.MINUS || first.getType() == MySqlLexer.PLUS) {
                last = at(statement, idx);
                if (last == null || !NUMBERS.contains(last.getType())) {
                    throw reject(sql, "NON_LITERAL_DECLARATION", order, first);
                }
                idx++;
            } else if (!NUMBERS.contains(first.getType()) && !SIMPLE_LITERALS.contains(first.getType())) {
                throw reject(sql, "NON_LITERAL_DECLARATION", order, first);
            }
            String literal = sql.substring(first.getStartIndex(), last.getStopIndex() + 1);
            literals.put(normalize(variable.getText()), literal);
            SqlSessionExpansion.Declaration declaration = new SqlSessionExpansion.Declaration();
            declaration.setVariable(variable.getText());
            declaration.setLiteral(literal);
            declaration.setLine(variable.getLine());
            declaration.setColumn(variable.getCharPositionInLine() + 1);
            result.getDeclarations().add(declaration);

            Token next = at(statement, idx);
            if (next == null || (next.getType() == MySqlLexer.SEMI && idx == size - 1)) {
                return;
            }
            if (next.getType() != MySqlLexer.COMMA) {
                throw reject(sql, "NON_LITERAL_DECLARATION", order, next);
            }
            idx++;
        }
    }

    /** The declaration line plus its trailing newline, so removing it leaves no blank gap. */
    private static int[] removalRange(String sql, List<Token> statement) {
        int start = statement.get(0).getStartIndex();
        int end = statement.get(statement.size() - 1).getStopIndex() + 1;
        while (end < sql.length() && (sql.charAt(end) == ' ' || sql.charAt(end) == '\t' || sql.charAt(end) == '\r')) {
            end++;
        }
        if (end < sql.length() && sql.charAt(end) == '\n') {
            end++;
        }
        return new int[] { start, end };
    }

    /**
     * True when the statement sits inside an open {@code BEGIN ... END} body. Statement splitting only
     * knows about semicolons, so a routine body arrives as several "statements"; a leading {@code SET @x}
     * inside one of them is routine code that must survive the rewrite verbatim.
     */
    private static boolean inProgramBody(List<List<Token>> statements, int order, int tokenIndex) {
        int depth = 0;
        for (int i = 0; i <= order; i++) {
            List<Token> statement = statements.get(i);
            int limit = i == order ? Math.min(tokenIndex, statement.size()) : statement.size();
            for (int j = 0; j < limit; j++) {
                int type = statement.get(j).getType();
                if (type == MySqlLexer.BEGIN) {
                    depth++;
                } else if (type == MySqlLexer.END && depth > 0) {
                    depth--;
                }
            }
        }
        return depth > 0;
    }

    private static Token at(List<Token> statement, int idx) {
        return idx < statement.size() ? statement.get(idx) : null;
    }

    /** User variables are case-insensitive and may be written quoted: {@code @x} or {@code @'x'}. */
    static String normalize(String text) {
        String name = text.substring(1);
        if (name.length() >= 2) {
            char head = name.charAt(0);
            if ((head == '\'' || head == '"' || head == '`') && name.charAt(name.length() - 1) == head) {
                name = name.substring(1, name.length() - 1);
            }
        }
        return name.toLowerCase(Locale.ROOT);
    }

    private static SqlExecutionPlanException reject(String sql, String reason, int order, Token at) {
        return new SqlExecutionPlanException(reason, order, at.getLine(), at.getCharPositionInLine() + 1, sourceLine(sql, at.getLine()));
    }

    /** The offending source line, trimmed, so the applicant can find it without counting lines. */
    private static String sourceLine(String sql, int line) {
        if (sql == null || line <= 0) {
            return null;
        }
        String[] lines = sql.split("\\r\\n|\\r|\\n", -1);
        if (line > lines.length) {
            return null;
        }
        String text = lines[line - 1].strip();
        return text.isEmpty() ? null : text;
    }
}
