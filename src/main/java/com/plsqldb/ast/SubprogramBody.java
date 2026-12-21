package com.plsqldb.ast;

import java.io.Serializable;
import java.util.Objects;

/**
 * Body of a stored procedure/function: either a PL/SQL block or a Java call spec.
 */
public sealed interface SubprogramBody extends Serializable permits SubprogramBody.PlsqlBody, SubprogramBody.JavaCallSpecBody {

    record PlsqlBody(PlsqlBlock block) implements SubprogramBody {
        public PlsqlBody {
            Objects.requireNonNull(block, "block");
        }
    }

    /**
     * Java call spec: AS LANGUAGE JAVA NAME 'ClassName.method(signature) [return ...]';
     */
    record JavaCallSpecBody(String javaName, SourcePos pos) implements SubprogramBody {
        public JavaCallSpecBody {
            Objects.requireNonNull(javaName, "javaName");
            Objects.requireNonNull(pos, "pos");
        }
    }
}
