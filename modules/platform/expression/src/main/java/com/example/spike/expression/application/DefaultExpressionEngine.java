package com.example.spike.expression.application;

import org.springframework.stereotype.Service;

import com.example.spike.expression.api.CostLimits;
import com.example.spike.expression.api.EvalContext;
import com.example.spike.expression.api.Evaluator;
import com.example.spike.expression.api.ExprType;
import com.example.spike.expression.api.ExpressionAst;
import com.example.spike.expression.api.ExpressionParser;
import com.example.spike.expression.api.SchemaView;
import com.example.spike.expression.api.TypeChecker;
import com.example.spike.expression.domain.DefaultEvaluator;
import com.example.spike.expression.domain.DefaultExpressionParser;
import com.example.spike.expression.domain.DefaultTypeChecker;

/**
 * Bean expression duy nhất: parser + type-checker + evaluator ngữ
 * nghĩa v2. Không trạng thái, an toàn dùng chung nhiều luồng.
 */
@Service
public class DefaultExpressionEngine
        implements ExpressionParser, TypeChecker, Evaluator {

    private final DefaultExpressionParser parser = new DefaultExpressionParser();
    private final DefaultTypeChecker typeChecker = new DefaultTypeChecker();
    private final DefaultEvaluator evaluator = new DefaultEvaluator();

    @Override
    public ExpressionAst parse(String source, CostLimits limits) {
        return parser.parse(source, limits);
    }

    @Override
    public ExprType check(ExpressionAst ast, SchemaView schema) {
        return typeChecker.check(ast, schema);
    }

    @Override
    public Object evaluate(ExpressionAst ast, EvalContext context,
                           CostLimits limits) {
        return evaluator.evaluate(ast, context, limits);
    }
}
