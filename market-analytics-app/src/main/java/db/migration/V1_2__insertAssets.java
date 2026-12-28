package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

public class V1_2__insertAssets extends BaseJavaMigration {

    @Override
    public void migrate(Context context) throws Exception {

        Connection connection = context.getConnection();

        String insertStagingSql = """
            INSERT INTO assets_staging (
                ticker, name, market, locale, primary_exchange, type,
                active, currency_symbol, currency_name, cik,
                composite_figi, share_class_figi, base_currency_symbol,
                base_currency_name, last_updated_utc
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

        int batchSize = 1000;
        int count = 0;

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(
                        getClass().getClassLoader().getResourceAsStream("data/assets.csv"),
                        StandardCharsets.UTF_8
                )
        );
             PreparedStatement pstmt = connection.prepareStatement(insertStagingSql)) {

            String line;
            boolean isHeader = true;

            while ((line = reader.readLine()) != null) {
                if (isHeader) {
                    isHeader = false;
                    continue;
                }

                String[] fields = parseCsvLine(line);

                pstmt.setString(1, getField(fields, 0));
                pstmt.setString(2, getField(fields, 1));
                pstmt.setString(3, getField(fields, 2));
                pstmt.setString(4, getField(fields, 3));
                pstmt.setString(5, getField(fields, 4));
                pstmt.setString(6, getField(fields, 5));

                String activeStr = getField(fields, 6);
                if (activeStr != null && !activeStr.isEmpty()) {
                    pstmt.setInt(7, Boolean.parseBoolean(activeStr) || activeStr.equals("1") ? 1 : 0);
                } else {
                    pstmt.setNull(7, java.sql.Types.NUMERIC);
                }

                pstmt.setString(8, getField(fields, 7));
                pstmt.setString(9, getField(fields, 8));

                String cikStr = getField(fields, 9);
                if (cikStr != null && !cikStr.isEmpty()) {
                    pstmt.setInt(10, Integer.parseInt(cikStr));
                } else {
                    pstmt.setNull(10, java.sql.Types.INTEGER);
                }

                pstmt.setString(11, getField(fields, 10));
                pstmt.setString(12, getField(fields, 11));
                pstmt.setString(13, getField(fields, 12));
                pstmt.setString(14, getField(fields, 13));

                String dateStr = getField(fields, 14);
                if (dateStr != null && !dateStr.isEmpty()) {
                    pstmt.setTimestamp(15, Timestamp.from(OffsetDateTime.parse(dateStr).toInstant()));
                } else {
                    pstmt.setNull(15, java.sql.Types.TIMESTAMP_WITH_TIMEZONE);
                }

                pstmt.addBatch();
                count++;

                if (count % batchSize == 0) {
                    pstmt.executeBatch();
                }
            }
            pstmt.executeBatch(); // Ejecutar el lote restante
        }

        try (Statement stmt = connection.createStatement()) {
            stmt.execute("""
                INSERT INTO assets (
                    ticker,
                    name,
                    market,
                    locale,
                    primary_exchange,
                    type,
                    active,
                    currency_symbol,
                    currency_name,
                    cik,
                    composite_figi,
                    share_class_figi,
                    base_currency_symbol,
                    base_currency_name,
                    ticker_type_id,
                    last_updated_utc
                )
                SELECT
                    s.ticker,
                    s.name,
                    s.market,
                    s.locale,
                    s.primary_exchange,
                    s.type,
                    s.active,
                    s.currency_symbol,
                    s.currency_name,
                    s.cik,
                    s.composite_figi,
                    s.share_class_figi,
                    s.base_currency_symbol,
                    s.base_currency_name,
                    tt.id AS ticker_type_id,
                    s.last_updated_utc
                FROM assets_staging s
                JOIN ticker_types tt
                  ON tt.code = s.type
                 AND tt.locale = s.locale
            """);
        }

        try (Statement stmt = connection.createStatement()) {
            stmt.execute("DELETE FROM assets_staging");
        }
    }

    private String getField(String[] fields, int index) {
        if (index < fields.length && fields[index] != null) {
            String val = fields[index].trim();
            if (val.startsWith("\"") && val.endsWith("\"") && val.length() >= 2) {
                val = val.substring(1, val.length() - 1);
            }
            return val.isEmpty() ? null : val;
        }
        return null;
    }

    private String[] parseCsvLine(String line) {
        List<String> tokens = new ArrayList<>();
        boolean inQuotes = false;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == ',' && !inQuotes) {
                tokens.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        tokens.add(sb.toString());
        return tokens.toArray(new String[0]);
    }

}
