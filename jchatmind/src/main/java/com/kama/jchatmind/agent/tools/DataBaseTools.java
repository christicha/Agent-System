package com.kama.jchatmind.agent.tools;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.util.ArrayList;
import java.util.List;

@Component
@Slf4j
public class DataBaseTools implements Tool {

    private final JdbcTemplate jdbcTemplate;

    public DataBaseTools(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public String getName() {
        return "dataBaseTool";
    }

    @Override
    public String getDescription() {
        return "Execute read-only PostgreSQL SELECT queries and return structured results.";
    }

    @Override
    public ToolType getType() {
        return ToolType.OPTIONAL;
    }

    @Override
    public String getFeedbackValidationStrategy() {
        return "Reject non-SELECT SQL, execute the read-only query, and verify that the JDBC result contains columns and rows.";
    }

    @org.springframework.ai.tool.annotation.Tool(
            name = "databaseQuery",
            description = "Execute a read-only PostgreSQL SELECT query. Returns a structured ToolResult."
    )
    public ToolResult<String> query(String sql) {
        if (sql == null || sql.isBlank()) {
            return ToolResult.failure("SQL cannot be empty", true, "Ask the user for a SELECT query.");
        }

        try {
            String trimmedSql = sql.trim();
            if (!trimmedSql.toUpperCase().startsWith("SELECT")) {
                log.warn("Rejected non-SELECT SQL: {}", sql);
                return ToolResult.failure("Only SELECT queries are supported", true,
                        "Rewrite the SQL as a read-only SELECT query.");
            }

            List<String> rows = jdbcTemplate.query(trimmedSql, (ResultSet rs) -> {
                List<String> resultRows = new ArrayList<>();
                ResultSetMetaData metaData = rs.getMetaData();
                int columnCount = metaData.getColumnCount();

                if (columnCount == 0) {
                    resultRows.add("(no columns)");
                    return resultRows;
                }

                List<String> columnNames = new ArrayList<>();
                for (int i = 1; i <= columnCount; i++) {
                    columnNames.add(metaData.getColumnName(i));
                }
                resultRows.add(String.join(" | ", columnNames));

                while (rs.next()) {
                    List<String> rowData = new ArrayList<>();
                    for (int i = 1; i <= columnCount; i++) {
                        Object value = rs.getObject(i);
                        rowData.add(value == null ? "NULL" : value.toString());
                    }
                    resultRows.add(String.join(" | ", rowData));
                }
                return resultRows;
            });

            if (rows == null || rows.isEmpty()) {
                return ToolResult.failure("Query returned no structured result", true,
                        "Check whether the table/columns exist and retry with a more specific SELECT query.");
            }
            return validateFeedback(ToolResult.success(
                    "Query result:\n" + String.join("\n", rows),
                    "SQL was read-only and returned a structured result set."
            ));
        } catch (Exception e) {
            log.error("Database query failed: {}", e.getMessage(), e);
            return ToolResult.failure("Database query failed: " + e.getMessage(), true,
                    "Inspect the SQL syntax, table names, and column names, then retry with SELECT only.");
        }
    }
}
