package com.meatproxy.autoflow.engine.expr

import com.meatproxy.autoflow.engine.model.VariableValue

sealed interface Expr {
    data class Literal(val value: VariableValue) : Expr
    data class VarRef(val name: String) : Expr
    data class ScopedVarRef(val scope: String, val name: String) : Expr
    data class ArrayLiteral(val items: List<Expr>) : Expr
    data class Unary(val op: UnaryOp, val operand: Expr) : Expr
    data class Binary(val op: BinaryOp, val left: Expr, val right: Expr) : Expr
    data class Ternary(val condition: Expr, val thenExpr: Expr, val elseExpr: Expr) : Expr
    data class IndexAccess(val target: Expr, val index: Expr) : Expr
    data class PropertyAccess(val target: Expr, val property: String) : Expr
    data class Call(val name: String, val args: List<Expr>) : Expr
}

enum class UnaryOp {
    NEGATE,
    NOT
}

enum class BinaryOp {
    NULL_COALESCE,
    OR,
    AND,
    EQ,
    NEQ,
    REGEX_MATCH,
    IN,
    LT,
    LTE,
    GT,
    GTE,
    ADD,
    SUB,
    MUL,
    DIV,
    MOD,
    POW
}

/**
 * Pure Kotlin Pratt (top-down operator precedence) parser for AutoFlow's single
 * canonical expression language.
 *
 * Precedence (lowest -> highest):
 * 1. Ternary `c ? a : b` (right-assoc)
 * 2. Null-coalesce `??` (right-assoc)
 * 3. Logical OR `||`
 * 4. Logical AND `&&`
 * 5. Equality `== != ~= in`
 * 6. Relational `< <= > >=`
 * 7. Additive `+ -`
 * 8. Multiplicative `* / %`
 * 9. Power `^` (right-assoc)
 * 10. Unary `- !`
 * 11. Postfix `[] . ()`
 */
object PrattExpressionParser {

    private val KNOWN_SCOPES = setOf("local", "profile", "global", "sys", "trigger")

    fun parse(input: String): Expr {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) {
            throw ExpressionSyntaxException(0, "Empty expression")
        }
        val tokens = ExprLexer.tokenize(trimmed)
        val parser = Parser(tokens)
        val expr = parser.parseExpression(minBp = 0)
        if (parser.peek().type != TokenType.EOF) {
            val unexpected = parser.peek()
            throw ExpressionSyntaxException(unexpected.position, "Unexpected token '${unexpected.lexeme}'")
        }
        return expr
    }

    private class Parser(private val tokens: List<Token>) {
        private var pos = 0

        fun peek(offset: Int = 0): Token =
            tokens.getOrElse(pos + offset) { tokens.last() }

        fun consume(): Token = tokens[pos++].also {
            if (pos > tokens.size) pos = tokens.size
        }

        fun expect(type: TokenType, message: String): Token {
            val tok = peek()
            if (tok.type != type) {
                throw ExpressionSyntaxException(tok.position, "$message (found '${tok.lexeme}')")
            }
            return consume()
        }

        fun parseExpression(minBp: Int): Expr {
            var left = parsePrefix()

            while (true) {
                val tok = peek()
                // Postfix indexing & property access
                when (tok.type) {
                    TokenType.LBRACKET -> {
                        if (BP_POSTFIX < minBp) break
                        consume()
                        val idx = parseExpression(0)
                        expect(TokenType.RBRACKET, "Expected ']'")
                        left = Expr.IndexAccess(left, idx)
                        continue
                    }
                    TokenType.DOT -> {
                        if (BP_POSTFIX < minBp) break
                        consume()
                        val prop = expect(TokenType.IDENT, "Expected property name after '.'")
                        left = if (left is Expr.VarRef && left.name in KNOWN_SCOPES) {
                            Expr.ScopedVarRef(left.name, prop.lexeme)
                        } else {
                            Expr.PropertyAccess(left, prop.lexeme)
                        }
                        continue
                    }
                    TokenType.QUESTION -> {
                        if (BP_TERNARY < minBp) break
                        consume()
                        val thenBranch = parseExpression(0)
                        expect(TokenType.COLON, "Expected ':' in ternary expression")
                        val elseBranch = parseExpression(BP_TERNARY)
                        left = Expr.Ternary(left, thenBranch, elseBranch)
                        continue
                    }
                    else -> Unit
                }

                val infix = infixBindingPower(tok.type) ?: break
                if (infix.leftBp < minBp) break
                consume()
                val right = parseExpression(infix.rightBp)
                left = Expr.Binary(infix.op, left, right)
            }

            return left
        }

        private fun parsePrefix(): Expr {
            val tok = peek()
            return when (tok.type) {
                TokenType.NUMBER -> {
                    consume()
                    val num = if (tok.lexeme.contains('.') || tok.lexeme.contains('e', true)) {
                        VariableValue.DoubleVal(
                            tok.lexeme.toDoubleOrNull()
                                ?: throw ExpressionSyntaxException(tok.position, "Invalid number '${tok.lexeme}'")
                        )
                    } else {
                        tok.lexeme.toLongOrNull()?.let(VariableValue::IntVal)
                            ?: VariableValue.DoubleVal(tok.lexeme.toDouble())
                    }
                    Expr.Literal(num)
                }
                TokenType.STRING -> {
                    consume()
                    Expr.Literal(VariableValue.Str(tok.lexeme))
                }
                TokenType.TRUE -> {
                    consume()
                    Expr.Literal(VariableValue.Bool(true))
                }
                TokenType.FALSE -> {
                    consume()
                    Expr.Literal(VariableValue.Bool(false))
                }
                TokenType.NULL -> {
                    consume()
                    Expr.Literal(VariableValue.Null)
                }
                TokenType.MINUS -> {
                    consume()
                    Expr.Unary(UnaryOp.NEGATE, parseExpression(BP_UNARY))
                }
                TokenType.BANG -> {
                    consume()
                    Expr.Unary(UnaryOp.NOT, parseExpression(BP_UNARY))
                }
                TokenType.LPAREN -> {
                    consume()
                    val inner = parseExpression(0)
                    expect(TokenType.RPAREN, "Expected ')'")
                    inner
                }
                TokenType.LBRACKET -> {
                    consume()
                    val items = mutableListOf<Expr>()
                    if (peek().type != TokenType.RBRACKET) {
                        items.add(parseExpression(0))
                        while (peek().type == TokenType.COMMA) {
                            consume()
                            items.add(parseExpression(0))
                        }
                    }
                    expect(TokenType.RBRACKET, "Expected ']'")
                    Expr.ArrayLiteral(items)
                }
                TokenType.IDENT -> {
                    consume()
                    if (peek().type == TokenType.LPAREN) {
                        consume()
                        val args = mutableListOf<Expr>()
                        if (peek().type != TokenType.RPAREN) {
                            args.add(parseExpression(0))
                            while (peek().type == TokenType.COMMA) {
                                consume()
                                args.add(parseExpression(0))
                            }
                        }
                        expect(TokenType.RPAREN, "Expected ')' after function arguments")
                        Expr.Call(tok.lexeme, args)
                    } else {
                        Expr.VarRef(tok.lexeme)
                    }
                }
                else -> throw ExpressionSyntaxException(tok.position, "Unexpected token '${tok.lexeme}'")
            }
        }

        private data class InfixInfo(val op: BinaryOp, val leftBp: Int, val rightBp: Int)

        private fun infixBindingPower(type: TokenType): InfixInfo? = when (type) {
            TokenType.NULL_COALESCE -> InfixInfo(BinaryOp.NULL_COALESCE, 20, 19)
            TokenType.OR_OR -> InfixInfo(BinaryOp.OR, 30, 31)
            TokenType.AND_AND -> InfixInfo(BinaryOp.AND, 40, 41)
            TokenType.EQ_EQ -> InfixInfo(BinaryOp.EQ, 50, 51)
            TokenType.BANG_EQ -> InfixInfo(BinaryOp.NEQ, 50, 51)
            TokenType.REGEX_MATCH -> InfixInfo(BinaryOp.REGEX_MATCH, 50, 51)
            TokenType.IN -> InfixInfo(BinaryOp.IN, 50, 51)
            TokenType.LT -> InfixInfo(BinaryOp.LT, 60, 61)
            TokenType.LT_EQ -> InfixInfo(BinaryOp.LTE, 60, 61)
            TokenType.GT -> InfixInfo(BinaryOp.GT, 60, 61)
            TokenType.GT_EQ -> InfixInfo(BinaryOp.GTE, 60, 61)
            TokenType.PLUS -> InfixInfo(BinaryOp.ADD, 70, 71)
            TokenType.MINUS -> InfixInfo(BinaryOp.SUB, 70, 71)
            TokenType.STAR -> InfixInfo(BinaryOp.MUL, 80, 81)
            TokenType.SLASH -> InfixInfo(BinaryOp.DIV, 80, 81)
            TokenType.PERCENT -> InfixInfo(BinaryOp.MOD, 80, 81)
            TokenType.CARET -> InfixInfo(BinaryOp.POW, 91, 90) // right-associative
            else -> null
        }

        companion object {
            const val BP_TERNARY = 10
            const val BP_UNARY = 88 // below POW (91) so -3^2 == -(3^2), above MUL (80)
            const val BP_POSTFIX = 110
        }
    }
}
