package com.market.analytics.db;

import com.market.analytics.db.mappers.AssetDataRowMapper;
import com.market.analytics.domain.AssetData;
import com.market.analytics.domain.AssetDataParams;
import com.market.analytics.domain.Temporality;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.math.NumberUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.List;

/**
 * @author Michel Barros
 */
@Slf4j
@Repository
public class DataHistoryRepositoryImpl implements DataHistoryRepository {

    private static final String ASSET_DATA_QUERY = "SELECT * FROM (SELECT * FROM data_history WHERE ticker = ? AND period = ? ORDER BY time DESC) OFFSET ? ROWS FETCH NEXT ? ROWS ONLY";
    // SELECT * FROM dataHistory where ticker = 'AAPL' and per = 'D' order by date, time limit 0, 15
    private static final String SAVE_HISTORY_DATA_QUERY = "INSERT INTO DATA_HISTORY_STAGING " +
            "(ticker, provider_ticker, period, time, close, high, low, open, otc, volume, volume_weighted) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String SAVE_INDICATORS_HISTORY_DATA_QUERY = "INSERT INTO indicators_history_staging " +
            "(ticker, provider_ticker, period, time, rsi, dipos, dineg, adx, atr, volatility, otc) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
//    INSERT INTO data_history
//            (asset_id, period, time, close, high, low, open, otc, volume, volume_weighted)
//    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
//    ON CONFLICT (asset_id, period, time)
//    DO NOTHING;

    private final JdbcTemplate jdbcTemplate;
    private final AssetDataRowMapper mapper;

    public DataHistoryRepositoryImpl(JdbcTemplate jdbcTemplate, AssetDataRowMapper mapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.mapper = mapper;
    }

    @Override
    public List<AssetData> getAssetData(AssetDataParams pagination) {
        log.info("Getting data history paginated");
        return this.jdbcTemplate.query(
                ASSET_DATA_QUERY,
                mapper::mapRow,
                pagination.ticker(),
                pagination.temporality().getPer(),
                calculatePageNumber(pagination),
                pagination.pageSize()
        );
    }

    @Override
    @Transactional
    public void saveAssetDataHistory(List<AssetData> dataHistory) {
        log.info("Saving data history");
        this.jdbcTemplate.batchUpdate(
                SAVE_HISTORY_DATA_QUERY,
                dataHistory,
                1000,
                (PreparedStatement ps, AssetData row) -> {
                    ps.setString(1, row.ticker());
                    ps.setString(2, row.providerTicker());
                    ps.setString(3, row.per());

                    if (row.dateTime() != null) {
                        ps.setTimestamp(4, Timestamp.from(row.dateTime().toInstant()));
                    } else {
                        ps.setNull(4, Types.TIMESTAMP_WITH_TIMEZONE);
                    }

                    setNullableDouble(ps, 5, row.close());
                    setNullableDouble(ps, 6, row.high());
                    setNullableDouble(ps, 7, row.low());
                    setNullableDouble(ps, 8, row.open());
                    ps.setInt(9, row.otc() ? 1 : 0);
                    setNullableDouble(ps, 10, row.vol());
                    setNullableDouble(ps, 11, row.volumeWeighted());
                }
        );
        this.jdbcTemplate.update("""
                MERGE INTO data_history dest
                USING (
                    SELECT
                        s.ticker,
                        s.provider_ticker,
                        a.id AS asset_id,
                        s.period,
                        s.time,
                        s.close,
                        s.high,
                        s.low,
                        s.open,
                        s.otc,
                        s.volume,
                        s.volume_weighted
                    FROM data_history_staging s
                    JOIN assets a
                        ON a.ticker = s.provider_ticker
                       AND (
                            (s.otc = 1 AND a.market = 'otc')
                            OR
                            ((s.otc IS NULL OR s.otc <> 1) AND a.market <> 'otc')
                       )
                ) src
                ON (
                    dest.asset_id = src.asset_id
                    AND dest.period = src.period
                    AND dest.time = src.time
                )
                WHEN NOT MATCHED THEN
                    INSERT (
                        ticker,
                        provider_ticker,
                        asset_id,
                        period,
                        time,
                        close,
                        high,
                        low,
                        open,
                        otc,
                        volume,
                        volume_weighted
                    )
                    VALUES (
                        src.ticker,
                        src.provider_ticker,
                        src.asset_id,
                        src.period,
                        src.time,
                        src.close,
                        src.high,
                        src.low,
                        src.open,
                        src.otc,
                        src.volume,
                        src.volume_weighted
                    )
                """);

        this.jdbcTemplate.update("TRUNCATE TABLE data_history_staging");
    }

    @Override
    public void cleanUpDataHistory(Temporality temporality, int timeLapse) {
        log.info("Cleaning up data history");
        String query = """
        DELETE FROM data_history
        WHERE id IN (
            SELECT id
            FROM (
                SELECT id,
                       ROW_NUMBER() OVER (
                           PARTITION BY provider_ticker
                           ORDER BY time DESC
                       ) as fila_num
                FROM data_history
                WHERE period = ?
            )
            WHERE fila_num > ?
        )
        """;
        int deletedRows = this.jdbcTemplate.update(query, temporality.name(), timeLapse);
        log.info("Old rows deleted {} for period {} {}", deletedRows, timeLapse, temporality.name());
    }

    @Override
    public void rsiIndicator(Temporality temporality) {
        log.info("Calculating 14 periods RSI indicator in temporality {}", temporality.name());
        String query = """
                MERGE INTO indicators_history dest
                USING (
                    WITH 
                    -- 1. Numeramos las filas para poder iterar sobre ellas
                    indexed_data AS (
                        SELECT 
                            asset_id, ticker, provider_ticker, period, time, close,
                            COALESCE(close - LAG(close) OVER (PARTITION BY asset_id, period ORDER BY time ASC), 0) as diff,
                            ROW_NUMBER() OVER (PARTITION BY asset_id, period ORDER BY time ASC) as rn
                        FROM data_history
                        WHERE period = ?
                    ),
                    -- 2. Identificamos ganancias y pérdidas
                    gains_losses AS (
                        SELECT 
                            asset_id, ticker, provider_ticker, period, time, close, diff, rn,
                            CASE WHEN diff > 0 THEN diff ELSE 0 END as gain,
                            CASE WHEN diff < 0 THEN ABS(diff) ELSE 0 END as loss
                        FROM indexed_data
                    ),
                    -- 3. Punto de partida: El primer RSI se calcula con media simple (SMA)
                    seed AS (
                        SELECT 
                            asset_id, ticker, provider_ticker, period, time, rn,
                            AVG(gain) OVER (PARTITION BY asset_id, period ORDER BY time ASC ROWS BETWEEN 13 PRECEDING AND CURRENT ROW) as avg_gain,
                            AVG(loss) OVER (PARTITION BY asset_id, period ORDER BY time ASC ROWS BETWEEN 13 PRECEDING AND CURRENT ROW) as avg_loss
                        FROM gains_losses
                        WHERE rn = 14
                    ),
                    -- 4. RECURSIVIDAD: Aplicamos el suavizado de Wilder fila por fila
                    wilder_recursive (asset_id, ticker, provider_ticker, period, time, rn, avg_gain, avg_loss) AS (
                        SELECT asset_id, ticker, provider_ticker, period, time, rn, avg_gain, avg_loss
                        FROM seed
                        UNION ALL
                        SELECT 
                            gl.asset_id, gl.ticker, gl.provider_ticker, gl.period, gl.time, gl.rn,
                            (wr.avg_gain * 13 + gl.gain) / 14 as avg_gain,
                            (wr.avg_loss * 13 + gl.loss) / 14 as avg_loss
                        FROM gains_losses gl
                        JOIN wilder_recursive wr ON gl.asset_id = wr.asset_id AND gl.period = wr.period AND gl.rn = wr.rn + 1
                    )
                    -- 5. Selección final con el cálculo del RSI
                    SELECT 
                        ticker, provider_ticker, asset_id, period, time,
                        CASE 
                            WHEN avg_loss = 0 THEN 100 
                            ELSE 100 - (100 / (1 + (avg_gain / avg_loss))) 
                        END as rsi
                    FROM wilder_recursive
                ) src
                ON (
                    dest.asset_id = src.asset_id 
                    AND dest.period = src.period 
                    AND dest.time = src.time
                )
                WHEN MATCHED THEN
                    UPDATE SET dest.rsi = src.rsi
                    WHERE dest.rsi IS NULL
                WHEN NOT MATCHED THEN
                    INSERT (ticker, provider_ticker, asset_id, period, time, rsi)
                    VALUES (src.ticker, src.provider_ticker, src.asset_id, src.period, src.time, src.rsi)
        """;
        this.jdbcTemplate.update(query, temporality.name());
    }

    @Override
    public void adxIndicator(Temporality temporality) {
        log.info("Calculating 14 periods ADX indicator in temporality {}", temporality.name());
        String query = """
               MERGE INTO indicators_history dest
               USING (
                   WITH\s
                   -- 1. Numeramos las filas para poder iterar sobre ellas
                   indexed_data AS (
                       SELECT\s
                           asset_id, ticker, provider_ticker, period, time, close,
                           COALESCE(close - LAG(close) OVER (PARTITION BY asset_id, period ORDER BY time ASC), 0) as diff,
                           ROW_NUMBER() OVER (PARTITION BY asset_id, period ORDER BY time ASC) as rn
                       FROM data_history
                       WHERE period = ?
                   ),
                   -- 2. Identificamos ganancias y pérdidas
                   gains_losses AS (
                       SELECT\s
                           asset_id, ticker, provider_ticker, period, time, close, diff, rn,
                           CASE WHEN diff > 0 THEN diff ELSE 0 END as gain,
                           CASE WHEN diff < 0 THEN ABS(diff) ELSE 0 END as loss
                       FROM indexed_data
                   ),
                   -- 3. Punto de partida: El primer RSI se calcula con media simple (SMA)
                   seed AS (
                       SELECT\s
                           asset_id, ticker, provider_ticker, period, time, rn,
                           AVG(gain) OVER (PARTITION BY asset_id, period ORDER BY time ASC ROWS BETWEEN 13 PRECEDING AND CURRENT ROW) as avg_gain,
                           AVG(loss) OVER (PARTITION BY asset_id, period ORDER BY time ASC ROWS BETWEEN 13 PRECEDING AND CURRENT ROW) as avg_loss
                       FROM gains_losses
                       WHERE rn = 14
                   ),
                   -- 4. RECURSIVIDAD: Aplicamos el suavizado de Wilder fila por fila
                   wilder_recursive (asset_id, ticker, provider_ticker, period, time, rn, avg_gain, avg_loss) AS (
                       SELECT asset_id, ticker, provider_ticker, period, time, rn, avg_gain, avg_loss
                       FROM seed
                       UNION ALL
                       SELECT\s
                           gl.asset_id, gl.ticker, gl.provider_ticker, gl.period, gl.time, gl.rn,
                           (wr.avg_gain * 13 + gl.gain) / 14 as avg_gain,
                           (wr.avg_loss * 13 + gl.loss) / 14 as avg_loss
                       FROM gains_losses gl
                       JOIN wilder_recursive wr ON gl.asset_id = wr.asset_id AND gl.period = wr.period AND gl.rn = wr.rn + 1
                   )
                   -- 5. Selección final de los datos calculados del RSI
                   SELECT\s
                       ticker, provider_ticker, asset_id, period, time,
                       CASE\s
                           WHEN avg_loss = 0 THEN 100\s
                           else 100 - (100 / (1 + (avg_gain / avg_loss)))\s
                       END as rsi
                   FROM wilder_recursive
               ) src
               ON (
                   dest.asset_id = src.asset_id\s
                   AND dest.period = src.period\s
                   AND dest.time = src.time
               )
               WHEN MATCHED THEN
                   UPDATE SET dest.rsi = src.rsi
                   WHERE dest.rsi IS NULL
               WHEN NOT MATCHED THEN
                   INSERT (ticker, provider_ticker, asset_id, period, time, rsi)
                   VALUES (src.ticker, src.provider_ticker, src.asset_id, src.period, src.time, src.rsi)
            """;
        this.jdbcTemplate.update(query, temporality.name());
    }

    @Override
    @Transactional
    public void saveIndicatorsHistory(List<AssetData> indicatorData) {
        log.info("Saving indicators history");

        this.jdbcTemplate.batchUpdate(
                SAVE_INDICATORS_HISTORY_DATA_QUERY,
                indicatorData,
                1000,
                (PreparedStatement ps, AssetData row) -> {
                    ps.setString(1, row.ticker());
                    ps.setString(2, row.providerTicker());
                    ps.setString(3, row.per());
                    if (row.dateTime() != null) {
                        ps.setTimestamp(4, Timestamp.from(row.dateTime().toInstant()));
                    } else {
                        ps.setNull(4, Types.TIMESTAMP_WITH_TIMEZONE);
                    }
                    setNullableDouble(ps, 5, row.rsi());
                    setNullableDouble(ps, 6, row.diPos());
                    setNullableDouble(ps,7, row.diNeg());
                    setNullableDouble(ps, 8, row.adx());
                    setNullableDouble(ps, 9, row.atr());
                    setNullableDouble(ps, 10, row.volatility());
                    ps.setInt(11, row.otc() ? 1 : 0);
                }
        );

        this.jdbcTemplate.update("""
                MERGE INTO indicators_history dest
                USING (
                     SELECT
                         s.ticker,
                         s.provider_ticker,
                         a.id AS asset_id,
                         s.period,
                         s.time,
                         s.rsi,
                         s.dipos,
                         s.dineg,
                         s.adx,
                         s.atr,
                         s.volatility
                     FROM indicators_history_staging s
                     JOIN assets a
                         ON a.ticker = s.provider_ticker
                        AND (
                             (s.otc = 1 AND a.market = 'otc')
                             OR
                             ((s.otc IS NULL OR s.otc <> 1) AND a.market <> 'otc')
                        )
                 ) src
                 ON (
                     dest.asset_id = src.asset_id
                     AND dest.period = src.period
                     AND dest.time = src.time
                 )
                 WHEN MATCHED THEN
                     UPDATE SET
                         dest.rsi = src.rsi,
                         dest.dipos = src.dipos,
                         dest.dineg = src.dineg,
                         dest.adx = src.adx,
                         dest.atr = src.atr,
                         dest.volatility = src.volatility
                 WHEN NOT MATCHED THEN
                     INSERT (
                         ticker,
                         provider_ticker,
                         asset_id,
                         period,
                         time,
                         rsi,
                         dipos,
                         dineg,
                         adx,
                         atr,
                         volatility
                     )
                     VALUES (
                         src.ticker,
                         src.provider_ticker,
                         src.asset_id,
                         src.period,
                         src.time,
                         src.rsi,
                         src.dipos,
                         src.dineg,
                         src.adx,
                         src.atr,
                         src.volatility
                     )
            """);

        this.jdbcTemplate.update("TRUNCATE TABLE indicators_history_staging");
    }

    private int calculatePageNumber(AssetDataParams pagination) {
        return (pagination.pageNumber() - NumberUtils.INTEGER_ONE) * pagination.pageSize() + NumberUtils.INTEGER_ONE;
    }

    private void setNullableDouble(PreparedStatement ps, int parameterIndex, Double value) throws SQLException {
        if (value != null) {
            ps.setDouble(parameterIndex, value);
        } else {
            ps.setNull(parameterIndex, Types.DOUBLE);
        }
    }

}
