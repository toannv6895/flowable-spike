package com.example.spike.datasource.api;

import java.util.List;

/**
 * Filter AST, the single wire format for every consumer.
 * react-querybuilder and grid filter models adapt to this shape;
 * no SQL or RSQL string crosses the contract.
 */
public sealed interface FilterNode {

    record And(List<FilterNode> children) implements FilterNode {
        public And {
            children = children == null ? List.of() : List.copyOf(children);
        }
    }

    record Or(List<FilterNode> children) implements FilterNode {
        public Or {
            children = children == null ? List.of() : List.copyOf(children);
        }
    }

    record Not(FilterNode child) implements FilterNode {
    }

    /** IN/NOT_IN/RANGE values are lists; RANGE is [from, to]. */
    record Comparison(String field, FilterOp op, Object value)
            implements FilterNode {
    }

    record IsNull(String field, boolean negated) implements FilterNode {
    }
}
