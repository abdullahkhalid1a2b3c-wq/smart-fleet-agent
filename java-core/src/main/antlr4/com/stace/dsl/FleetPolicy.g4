grammar FleetPolicy;

policyScript
    : policyRule* EOF
    ;

policyRule
    : WHEN condition THEN action SEMI
    ;

condition
    : LPAREN condition RPAREN                  # ParenCondition
    | condition AND condition                  # AndCondition
    | condition OR condition                   # OrCondition
    | IDENTIFIER compOp NUMBER                 # ComparisonCondition
    ;

compOp
    : LT
    | LE
    | GT
    | GE
    | EQ
    | NE
    ;

action
    : DISPATCH STRING                          # DispatchActionRule
    ;

WHEN     : 'WHEN' ;
THEN     : 'THEN' ;
DISPATCH : 'DISPATCH' ;
AND      : 'AND' ;
OR       : 'OR' ;

LT       : '<' ;
LE       : '<=' ;
GT       : '>' ;
GE       : '>=' ;
EQ       : '==' ;
NE       : '!=' ;

LPAREN   : '(' ;
RPAREN   : ')' ;
SEMI     : ';' ;

IDENTIFIER
    : [a-zA-Z_][a-zA-Z0-9_]*
    ;

NUMBER
    : '-'? [0-9]+ ('.' [0-9]+)?
    ;

STRING
    : '"' (~["\r\n])* '"'
    ;

WS
    : [ \t\r\n]+ -> skip
    ;

LINE_COMMENT
    : '//' ~[\r\n]* -> skip
    ;
