# Regenerating the diagrams
Requires Java and Graphviz (`dot`).

    cd docs/uml/src
    export PLANTUML_LIMIT_SIZE=16384
    java -jar plantuml.jar -tpng -o ../images *.puml
    java -jar plantuml.jar -tsvg -o ../images *.puml

Or paste any `.puml` file into https://www.plantuml.com/plantuml or use the VS Code "PlantUML" extension (Alt+D to preview).
