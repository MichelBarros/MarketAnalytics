-- Creación de la tabla maestra de tipos de tickers
CREATE TABLE ticker_types (
    id SMALLINT GENERATED ALWAYS AS IDENTITY,
    asset_class VARCHAR2(25) NOT NULL,
    code VARCHAR2(25) NOT NULL,
    description VARCHAR2(50) NOT NULL,
    locale VARCHAR2(10) NOT NULL,
    CONSTRAINT pk_ticker_types PRIMARY KEY (id)
);

-- Creación del índice compuesto para búsquedas optimizadas
CREATE INDEX idx_ticker_types_lookup ON ticker_types (asset_class, code, locale);


-- Creación de la tabla de activos (assets) compatible con Oracle 19c
CREATE TABLE assets (
    id INTEGER GENERATED ALWAYS AS IDENTITY,
    ticker VARCHAR2(20) NOT NULL,
    name VARCHAR2(250) NOT NULL,
    market VARCHAR2(25) NOT NULL,
    locale VARCHAR2(10) NOT NULL,
    primary_exchange VARCHAR2(15) NULL,
    type VARCHAR2(10) NOT NULL,
    ticker_type_id SMALLINT NOT NULL,
    active NUMBER(1) NOT NULL,
    currency_symbol VARCHAR2(10) NULL,
    currency_name VARCHAR2(50) NULL,
    cik INTEGER NULL,
    composite_figi VARCHAR2(45) NULL,
    share_class_figi VARCHAR2(45) NULL,
    base_currency_symbol VARCHAR2(25) NULL,
    base_currency_name VARCHAR2(50) NULL,
    last_updated_utc TIMESTAMP WITH TIME ZONE NULL,
    market_cap NUMBER(19) NULL,
    description VARCHAR2(1000) NULL,
    sic_code VARCHAR2(10) NULL,
    sic_description VARCHAR2(45) NULL,
    ticker_root VARCHAR2(20) NULL,
    homepage_url VARCHAR2(45) NULL,
    total_employees INTEGER NULL,
    list_date DATE NULL,
    logo_url VARCHAR2(200) NULL,
    icon_url VARCHAR2(200) NULL,
    share_class_shares_outstanding NUMBER(19) NULL,
    weighted_shares_outstanding NUMBER(19) NULL,
    round_lot INTEGER NULL,
    CONSTRAINT pk_assets PRIMARY KEY (id),
    CONSTRAINT fk_assets_ticker_type FOREIGN KEY (ticker_type_id) REFERENCES ticker_types(id)
);

-- Creación del índice compuesto principal para búsquedas avanzadas
CREATE INDEX idx_assets_lookup_extended ON assets (ticker, name, market, locale, type, ticker_type_id, market_cap);

-- Creación del segundo índice compuesto para búsquedas rápidas por ticker y mercado
CREATE INDEX idx_assets_ticker_market ON assets (ticker, market);


-- Creación de la tabla temporal de staging para activos (Spring Batch Staging)
CREATE GLOBAL TEMPORARY TABLE assets_staging (
    ticker VARCHAR2(20),
    name VARCHAR2(250),
    market VARCHAR2(25),
    locale VARCHAR2(10),
    primary_exchange VARCHAR2(15),
    type VARCHAR2(10),
    active NUMBER(1),
    currency_symbol VARCHAR2(10),
    currency_name VARCHAR2(50),
    cik INTEGER,
    composite_figi VARCHAR2(45),
    share_class_figi VARCHAR2(45),
    base_currency_symbol VARCHAR2(25),
    base_currency_name VARCHAR2(50),
    last_updated_utc TIMESTAMP WITH TIME ZONE NULL
) ON COMMIT PRESERVE ROWS;


-- Creación de la tabla de historial de datos financieros (data_history) compatible con Oracle 19c
CREATE TABLE data_history (
    id NUMBER(19) GENERATED ALWAYS AS IDENTITY,
    ticker VARCHAR2(20) NOT NULL,
    provider_ticker VARCHAR2(20) NOT NULL,
    asset_id INTEGER NOT NULL,
    period VARCHAR2(10) NOT NULL,
    time TIMESTAMP WITH TIME ZONE NOT NULL,
    close NUMBER(18,8) NOT NULL,
    high NUMBER(18,8) NOT NULL,
    low NUMBER(18,8) NOT NULL,
    open NUMBER(18,8) NOT NULL,
    otc NUMBER(1) NULL,
    volume NUMBER(20,4) NOT NULL,
    volume_weighted NUMBER(20,4) NOT NULL,
    CONSTRAINT pk_data_history PRIMARY KEY (id),
    CONSTRAINT fk_data_history_asset FOREIGN KEY (asset_id) REFERENCES assets(id)
);

-- Creación del índice compuesto para optimizar consultas de series temporales
CREATE INDEX idx_data_history_lookup ON data_history (asset_id, period, time);


-- Creación de la tabla temporal de staging para el historial de datos (Spring Batch Staging)
CREATE GLOBAL TEMPORARY TABLE data_history_staging (
    ticker VARCHAR2(20) NOT NULL,
    provider_ticker VARCHAR2(20) NOT NULL,
    period VARCHAR2(10) NOT NULL,
    time TIMESTAMP WITH TIME ZONE NOT NULL,
    close NUMBER(18,8) NOT NULL,
    high NUMBER(18,8) NOT NULL,
    low NUMBER(18,8) NOT NULL,
    open NUMBER(18,8) NOT NULL,
    otc NUMBER(1) NULL,
    volume NUMBER(20,4) NOT NULL,
    volume_weighted NUMBER(20,4) NOT NULL
) ON COMMIT PRESERVE ROWS;

-- Creación del índice para optimizar consultas por ticker y estado OTC en la tabla temporal
CREATE INDEX idx_data_history_staging_lookup ON data_history_staging (ticker, otc);


-- Creación de la tabla de historial de indicadores técnicos (indicators_history) compatible con Oracle 19c
CREATE TABLE indicators_history (
    id NUMBER(19) GENERATED ALWAYS AS IDENTITY,
    ticker VARCHAR2(20) NOT NULL,
    provider_ticker VARCHAR2(20) NOT NULL,
    asset_id INTEGER NOT NULL,
    period VARCHAR2(10) NOT NULL,
    time TIMESTAMP WITH TIME ZONE NOT NULL,
    rsi NUMBER(10,4) NULL,
    dipos NUMBER(10,4) NULL,
    dineg NUMBER(10,4) NULL,
    adx NUMBER(10,4) NULL,
    atr NUMBER(10,4) NULL,
    volatility NUMBER(10,4) NULL,
    CONSTRAINT pk_indicators_history PRIMARY KEY (id),
    CONSTRAINT fk_indicators_history_asset FOREIGN KEY (asset_id) REFERENCES assets(id)
);

-- Creación del índice compuesto en orden descendente para optimizar series temporales y análisis técnico
CREATE INDEX idx_indicators_history_lookup ON indicators_history (asset_id DESC, period DESC, time DESC);

-- Creación de la tabla temporal de staging para indicadores técnicos (Spring Batch Staging)
CREATE GLOBAL TEMPORARY TABLE indicators_history_staging (
    ticker VARCHAR2(20),
    provider_ticker VARCHAR2(20),
    period VARCHAR2(10),
    time TIMESTAMP WITH TIME ZONE,
    rsi NUMBER(10,4),
    dipos NUMBER(10,4),
    dineg NUMBER(10,4),
    adx NUMBER(10,4),
    atr NUMBER(10,4),
    volatility NUMBER(10,4),
    otc NUMBER(1)
) ON COMMIT PRESERVE ROWS;

-- Creación del índice para optimizar consultas por ticker y estado OTC en la tabla temporal
CREATE INDEX idx_indicators_staging_lookup ON indicators_history_staging (ticker, otc);