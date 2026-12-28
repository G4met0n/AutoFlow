package com.meatproxy.autoflow.engine.expr

class ExpressionSyntaxException(
    val position: Int,
    override val message: String
) : RuntimeException("Syntax error at $position: $message")

class ExpressionEvaluationException(
    override val message: String
) : RuntimeException(message)

enum class TokenType {
    NUMBER,
    STRING,
    IDENT,
    TRUE,
    FALSE,
    NULL,
    IN,
    LPAREN,
    RPAREN,
    LBRACKET,
    RBRACKET,
    DOT,
    COMMA,
    QUESTION,
    COLON,
    NULL_COALESCE,
    PLUS,
    MINUS,
    STAR,
    SLASH,
    PERCENT,
    CARET,
    BANG,
    EQ_EQ,
    BANG_EQ,
    REGEX_MATCH,
    LT,
    LT_EQ,
    GT,
    GT_EQ,
    AND_AND,
    OR_OR,
    EOF
}

data class Token(
    val type: TokenType,
    val lexeme: String,
    val position: Int
)

/**
 * Hand-written allocation-lean lexer for AutoFlow's single canonical expression syntax.
 */
object ExprLexer {

    fun tokenize(input: String): List<Token> {
        val tokens = ArrayList<Token>()
        var i = 0
        val n = input.length

        while (i < n) {
            val c = input[i]
            when {
                c.isWhitespace() -> i++
                c == '(' -> { tokens.add(Token(TokenType.LPAREN, "(", i)); i++ }
                c == ')' -> { tokens.add(Token(TokenType.RPAREN, ")", i)); i++ }
                c == '[' -> { tokens.add(Token(TokenType.LBRACKET, "[", i)); i++ }
                c == ']' -> { tokens.add(Token(TokenType.RBRACKET, "]", i)); i++ }
                c == '.' -> { tokens.add(Token(TokenType.DOT, ".", i)); i++ }
                c == ',' -> { tokens.add(Token(TokenType.COMMA, ",", i)); i++ }
                c == ':' -> { tokens.add(Token(TokenType.COLON, ":", i)); i++ }
                c == '+' -> { tokens.add(Token(TokenType.PLUS, "+", i)); i++ }
                c == '-' -> { tokens.add(Token(TokenType.MINUS, "-", i)); i++ }
                c == '*' -> { tokens.add(Token(TokenType.STAR, "*", i)); i++ }
                c == '/' -> { tokens.add(Token(TokenType.SLASH, "/", i)); i++ }
                c == '%' -> { tokens.add(Token(TokenType.PERCENT, "%", i)); i++ }
                c == '^' -> { tokens.add(Token(TokenType.CARET, "^", i)); i++ }
                c == '?' -> {
                    if (i + 1 < n && input[i + 1] == '?') {
                        tokens.add(Token(TokenType.NULL_COALESCE, "??", i))
                        i += 2
                    } else {
                        tokens.add(Token(TokenType.QUESTION, "?", i))
                        i++
                    }
                }
                c == '=' -> {
                    if (i + 1 < n && input[i + 1] == '=') {
                        tokens.add(Token(TokenType.EQ_EQ, "==", i))
                        i += 2
                    } else {
                        throw ExpressionSyntaxException(i, "Unexpected '='; did you mean '=='?")
                    }
                }
                c == '!' -> {
                    if (i + 1 < n && input[i + 1] == '=') {
                        tokens.add(Token(TokenType.BANG_EQ, "!=", i))
                        i += 2
                    } else {
                        tokens.add(Token(TokenType.BANG, "!", i))
                        i++
                    }
                }
                c == '~' -> {
                    if (i + 1 < n && input[i + 1] == '=') {
                        tokens.add(Token(TokenType.REGEX_MATCH, "~=", i))
                        i += 2
                    } else {
                        throw ExpressionSyntaxException(i, "Unexpected '~'; did you mean '~='?")
                    }
                }
                c == '<' -> {
                    if (i + 1 < n && input[i + 1] == '=') {
                        tokens.add(Token(TokenType.LT_EQ, "<=", i))
                        i += 2
                    } else {
                        tokens.add(Token(TokenType.LT, "<", i))
                        i++
                    }
                }
                c == '>' -> {
                    if (i + 1 < n && input[i + 1] == '=') {
                        tokens.add(Token(TokenType.GT_EQ, ">=", i))
                        i += 2
                    } else {
                        tokens.add(Token(TokenType.GT, ">", i))
                        i++
                    }
                }
                c == '&' -> {
                    if (i + 1 < n && input[i + 1] == '&') {
                        tokens.add(Token(TokenType.AND_AND, "&&", i))
                        i += 2
                    } else {
                        throw ExpressionSyntaxException(i, "Unexpected '&'; did you mean '&&'?")
                    }
                }
                c == '|' -> {
                    if (i + 1 < n && input[i + 1] == '|') {
                        tokens.add(Token(TokenType.OR_OR, "||", i))
                        i += 2
                    } else {
                        throw ExpressionSyntaxException(i, "Unexpected '|'; did you mean '||'?")
                    }
                }
                c == '\'' || c == '"' -> {
                    val start = i
                    val quote = c
                    i++
                    val sb = StringBuilder()
                    var closed = false
                    while (i < n) {
                        val ch = input[i]
                        if (ch == '\\') {
                            if (i + 1 >= n) throw ExpressionSyntaxException(i, "Unterminated escape sequence")
                            val esc = input[i + 1]
                            when (esc) {
                                'n' -> sb.append('\n')
                                'r' -> sb.append('\r')
                                't' -> sb.append('\t')
                                '\\' -> sb.append('\\')
                                '\'' -> sb.append('\'')
                                '"' -> sb.append('"')
                                else -> sb.append(esc)
                            }
                            i += 2
                        } else if (ch == quote) {
                            i++
                            closed = true
                            break
                        } else {
                            sb.append(ch)
                            i++
                        }
                    }
                    if (!closed) throw ExpressionSyntaxException(start, "Unterminated string literal")
                    tokens.add(Token(TokenType.STRING, sb.toString(), start))
                }
                c.isDigit() -> {
                    val start = i
                    var hasDot = false
                    while (i < n) {
                        val ch = input[i]
                        if (ch.isDigit()) {
                            i++
                        } else if (ch == '.' && !hasDot && i + 1 < n && input[i + 1].isDigit()) {
                            hasDot = true
                            i++
                        } else {
                            break
                        }
                    }
                    if (i < n && (input[i] == 'e' || input[i] == 'E')) {
                        val expStart = i
                        i++
                        if (i < n && (input[i] == '+' || input[i] == '-')) i++
                        if (i >= n || !input[i].isDigit()) {
                            throw ExpressionSyntaxException(expStart, "Invalid exponent in number literal")
                        }
                        while (i < n && input[i].isDigit()) i++
                    }
                    tokens.add(Token(TokenType.NUMBER, input.substring(start, i), start))
                }
                isIdentStart(c) -> {
                    val start = i
                    i++
                    while (i < n && isIdentPart(input[i])) i++
                    val word = input.substring(start, i)
                    val type = when (word) {
                        "true" -> TokenType.TRUE
                        "false" -> TokenType.FALSE
                        "null" -> TokenType.NULL
                        "in" -> TokenType.IN
                        else -> TokenType.IDENT
                    }
                    tokens.add(Token(type, word, start))
                }
                else -> throw ExpressionSyntaxException(i, "Unexpected character '$c'")
            }
        }

        tokens.add(Token(TokenType.EOF, "", n))
        return tokens
    }

    private fun isIdentStart(c: Char): Boolean = c.isLetter() || c == '_'
    private fun isIdentPart(c: Char): Boolean = c.isLetterOrDigit() || c == '_'
}
