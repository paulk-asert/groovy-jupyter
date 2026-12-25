/*
 *  Licensed to the Apache Software Foundation (ASF) under one
 *  or more contributor license agreements.  See the NOTICE file
 *  distributed with this work for additional information
 *  regarding copyright ownership.  The ASF licenses this file
 *  to you under the Apache License, Version 2.0 (the
 *  "License"); you may not use this file except in compliance
 *  with the License.  You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing,
 *  software distributed under the License is distributed on an
 *  "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 *  KIND, either express or implied.  See the License for the
 *  specific language governing permissions and limitations
 *  under the License.
 */
// DuckDB 2.0.1.0, as duckdb: a Groovy Sql on an in-memory database, so duckdb.rows 'select ...' shows a table
//
// duckdb is a groovy.sql.Sql, so all of Groovy SQL applies: rows, firstRow, eachRow, execute,
// withBatch, and GString values as JDBC parameters. DuckDB also queries files directly:
//   duckdb.rows "select * from 'whisky.csv'"   (also Parquet and JSON files)
// For a database in a file, before loading this profile: profileSettings 'duckdb', url: 'jdbc:duckdb:data.duckdb'

// %% settings
setting 'url', "the database's JDBC URL: in memory, or for a file, jdbc:duckdb:data.duckdb", variable: 'duckdbUrl',
        initial: 'jdbc:duckdb:', shown: { it.replaceFirst('[?;].*', '') } // which can hold a token

// %%
provides 'duckdb'

// %%
@Grab('org.duckdb:duckdb_jdbc:2.0.1.0')
import groovy.sql.Sql

// %%
duckdb = Sql.newInstance(setting('url'))
"DuckDB ${duckdb.firstRow('select version() as v').v} as duckdb: duckdb.rows 'select ...' shows a table"
