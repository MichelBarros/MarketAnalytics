CREATE OR REPLACE PROCEDURE upsert_assets (
    p_ticker                IN VARCHAR2,
    p_name                  IN VARCHAR2,
    p_market                IN VARCHAR2,
    p_locale                IN VARCHAR2,
    p_primary_exchange      IN VARCHAR2,
    p_type                  IN VARCHAR2,
    p_active                IN NUMBER,
    p_currency_symbol       IN VARCHAR2,
    p_currency_name         IN VARCHAR2,
    p_cik                   IN INTEGER,
    p_composite_figi        IN VARCHAR2,
    p_share_class_figi      IN VARCHAR2,
    p_base_currency_symbol  IN VARCHAR2,
    p_base_currency_name    IN VARCHAR2,
    p_last_updated_utc      IN TIMESTAMP WITH TIME ZONE
) AS
    v_ticker_type_id SMALLINT;
    e_ticker_type_not_found EXCEPTION;
    PRAGMA EXCEPTION_INIT(e_ticker_type_not_found, -20001);
BEGIN
    -- 1. Obtener y validar el ticker_type_id desde la tabla maestra
BEGIN
SELECT id
INTO v_ticker_type_id
FROM ticker_types
WHERE code = p_type
  AND ROWNUM = 1;
EXCEPTION
        WHEN NO_DATA_FOUND THEN
            v_ticker_type_id := NULL;
END;

    IF v_ticker_type_id IS NULL THEN
        RAISE_APPLICATION_ERROR(-20001, 'Ticker type not found for code: ' || p_type);
END IF;

    -- 2. Operación Upsert utilizando MERGE INTO (Estándar optimizado para Oracle)
MERGE INTO assets dest
    USING (
        SELECT
            p_ticker AS ticker,
            p_name AS name,
            p_market AS market,
            p_locale AS locale,
            p_primary_exchange AS primary_exchange,
            p_type AS type,
            v_ticker_type_id AS ticker_type_id,
            p_active AS active,
            p_currency_symbol AS currency_symbol,
            p_currency_name AS currency_name,
            p_cik AS cik,
            p_composite_figi AS composite_figi,
            p_share_class_figi AS share_class_figi,
            p_base_currency_symbol AS base_currency_symbol,
            p_base_currency_name AS base_currency_name,
            p_last_updated_utc AS last_updated_utc
        FROM DUAL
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
                     );

COMMIT;
END upsert_assets;
/