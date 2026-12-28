package com.market.analytics.db;

import com.market.analytics.db.mappers.TickerDetailsRowMapper;
import com.market.analytics.domain.ResultsTickerDetails;
import com.market.analytics.domain.Ticker;
import com.market.analytics.domain.TickerDetails;
import com.market.analytics.domain.TickerSymbols;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.math.NumberUtils;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;

/**
 * @author Michel Barros
 */
@Slf4j
@Repository
public class AssetsRepositoryImpl implements AssetsRepository {

    private static final String SAVE_TICKER_DETAILS_QUERY = "INSERT INTO assets " +
            "(ticker, name, market, locale, primary_exchange, type, active, currency_name, " +
            "cik, composite_figi, share_class_figi, market_cap, description, sic_code, sic_description, " +
            "ticker_root, homepage_url, total_employees, list_date, logo_url, icon_url, share_class_shares_outstanding, " +
            "weighted_shares_outstanding, round_lot) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String VALIDATE_TICKER_QUERY = "SELECT id FROM assets WHERE ticker = ?";
    private static final String GET_TICKER_QUERY = "SELECT * FROM assets WHERE ticker = ?";
    private static final String UPSERT_ASSETS_QUERY = "SELECT upsert_assets(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
    private static final String GET_ASSETS_COLUMNS = "SELECT column_name \n" +
            "FROM information_schema.columns \n" +
            "WHERE table_schema = 'public' \n" +
            "AND table_name = 'assets_staging' ORDER BY ordinal_position";

    private static final char DELIMITER = '|';

    private final JdbcTemplate jdbcTemplate;
    private final TickerDetailsRowMapper mapper;

    public AssetsRepositoryImpl(JdbcTemplate jdbcTemplate, TickerDetailsRowMapper mapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.mapper = mapper;
    }


    @Override
    public List<String> getAssetsColumns() {
        return this.jdbcTemplate.queryForList(
                GET_ASSETS_COLUMNS,
                String.class
        );
    }

    @Override
    public void upsertAssets(TickerSymbols tickerSymbols) {
        log.debug("Upserting assets");
        copyToStaging(tickerSymbols);
        upsertFromStaging();
    }

    @Override
    public void addTicker(TickerDetails tickerDetails) {
        log.info("Saving ticker details");
        this.jdbcTemplate.update(SAVE_TICKER_DETAILS_QUERY,
                tickerDetails.results().ticker(), tickerDetails.results().name(),
                tickerDetails.results().market(), tickerDetails.results().locale(),
                tickerDetails.results().primaryExchange(), tickerDetails.results().type(),
                tickerDetails.results().active(), tickerDetails.results().currencyName(),
                tickerDetails.results().cik(), tickerDetails.results().compositeFigi(),
                tickerDetails.results().shareClassFigi(), tickerDetails.results().marketCap(),
                tickerDetails.results().description(), tickerDetails.results().sicCode(),
                tickerDetails.results().sicDescription(), tickerDetails.results().tickerRoot(),
                tickerDetails.results().homepageUrl(), tickerDetails.results().totalEmployees(),
                tickerDetails.results().listDate(), tickerDetails.results().branding().logoUrl(),
                tickerDetails.results().branding().iconUrl(), tickerDetails.results().shareClassSharesOutstanding(),
                tickerDetails.results().weightedSharesOutstanding(), tickerDetails.results().roundLot());
    }

    @Override
    public boolean validateTicker(String ticker) {
        log.info("Validating ticker");
        List<Ticker> response = this.jdbcTemplate.query(
                VALIDATE_TICKER_QUERY,
                mapper::mapRow,
                ticker
        );
        return !response.isEmpty() && response.size() == NumberUtils.INTEGER_ONE;
    }

    @Override
    public List<Ticker> getTicker(String ticker) {
        log.info("Getting ticker information");
        return this.jdbcTemplate.query(
                GET_TICKER_QUERY,
                mapper::mapRow,
                ticker
        );
    }

    private String getType(ResultsTickerDetails row) {
        if (row.market().equals("fx")) {
            return "FX";
        } else if (row.market().equals("crypto")) {
            return "CRYPTO";
        }
        return row.type();
    }

    private void copyToStaging(TickerSymbols tickerSymbols) {
        log.debug("Inserting into assets_staging using JDBC Batch");

        String insertStagingSql = """
            INSERT INTO assets_staging (
                ticker, name, market, locale, primary_exchange, type,
                active, currency_symbol, currency_name, cik,
                composite_figi, share_class_figi, base_currency_symbol,
                base_currency_name, last_updated_utc
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

        List<ResultsTickerDetails> results = tickerSymbols.results();

        jdbcTemplate.batchUpdate(insertStagingSql, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                ResultsTickerDetails row = results.get(i);

                ps.setString(1, row.ticker());
                ps.setString(2, row.name());
                ps.setString(3, row.market());
                ps.setString(4, row.locale());
                ps.setString(5, row.primaryExchange());
                ps.setString(6, getType(row));

                if (row.active() != null) {
                    ps.setInt(7, row.active() ? 1 : 0);
                } else {
                    ps.setNull(7, java.sql.Types.NUMERIC);
                }

                ps.setString(8, row.currencySymbol());
                ps.setString(9, row.currencyName());

                if (row.cik() != 0) {
                    ps.setLong(10, row.cik());
                } else {
                    ps.setNull(10, java.sql.Types.INTEGER);
                }

                ps.setString(11, row.compositeFigi());
                ps.setString(12, row.shareClassFigi());
                ps.setString(13, row.baseCurrencySymbol());
                ps.setString(14, row.baseCurrencyName());

                if (row.lastUpdatedUtc() != null) {
                    ps.setTimestamp(15, Timestamp.from(row.lastUpdatedUtc()));
                } else {
                    ps.setNull(15, java.sql.Types.TIMESTAMP_WITH_TIMEZONE);
                }
            }

            @Override
            public int getBatchSize() {
                return results.size();
            }
        });
    }

    private void upsertFromStaging() {
        log.debug("UPSERT assets from staging using Oracle MERGE INTO");

        jdbcTemplate.update("""
            MERGE INTO assets dest
            USING (
                SELECT 
                    s.ticker,
                    s.name,
                    s.market,
                    s.locale,
                    s.primary_exchange,
                    s.type,
                    tt.id AS ticker_type_id,
                    s.active,
                    s.currency_symbol,
                    s.currency_name,
                    s.cik,
                    s.composite_figi,
                    s.share_class_figi,
                    s.base_currency_symbol,
                    s.base_currency_name,
                    s.last_updated_utc
                FROM assets_staging s
                JOIN ticker_types tt
                    ON tt.code = s.type
            ) src
            ON (dest.ticker = src.ticker AND dest.market = src.market)
            WHEN MATCHED THEN
                UPDATE SET
                    dest.name = src.name,
                    dest.locale = src.locale,
                    dest.primary_exchange = src.primary_exchange,
                    dest.type = src.type,
                    dest.ticker_type_id = src.ticker_type_id,
                    dest.active = src.active,
                    dest.currency_symbol = src.currency_symbol,
                    dest.currency_name = src.currency_name,
                    dest.cik = src.cik,
                    dest.composite_figi = src.composite_figi,
                    dest.share_class_figi = src.share_class_figi,
                    dest.base_currency_symbol = src.base_currency_symbol,
                    dest.base_currency_name = src.base_currency_name,
                    dest.last_updated_utc = src.last_updated_utc
            WHEN NOT MATCHED THEN
                INSERT (
                    ticker, name, market, locale, primary_exchange, type,
                    ticker_type_id, active, currency_symbol, currency_name,
                    cik, composite_figi, share_class_figi, base_currency_symbol,
                    base_currency_name, last_updated_utc
                ) VALUES (
                    src.ticker, src.name, src.market, src.locale, src.primary_exchange, src.type,
                    src.ticker_type_id, src.active, src.currency_symbol, src.currency_name,
                    src.cik, src.composite_figi, src.share_class_figi, src.base_currency_symbol,
                    src.base_currency_name, src.last_updated_utc
                )
            """);

        jdbcTemplate.execute("DELETE FROM assets_staging");
    }

}
