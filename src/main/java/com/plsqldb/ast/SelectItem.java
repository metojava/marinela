package com.plsqldb.ast;

import java.io.Serializable;
import java.util.Objects;

/**
 * A projection item in a SELECT list.
 */
public sealed interface SelectItem extends Serializable permits SelectItem.AllColumns, SelectItem.QualifiedAllColumns, SelectItem.ExpressionItem {

    record AllColumns(SourcePos pos) implements SelectItem {
        public AllColumns {
            Objects.requireNonNull(pos, "pos");
        }
    }

    record QualifiedAllColumns(String qualifier, SourcePos pos) implements SelectItem {
        public QualifiedAllColumns {
            Objects.requireNonNull(qualifier, "qualifier");
            Objects.requireNonNull(pos, "pos");
        }
    }

    record ExpressionItem(Expression expression, String alias) implements SelectItem {
        public ExpressionItem {
            Objects.requireNonNull(expression, "expression");
        }
    }
}
