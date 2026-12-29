package com.elibrary.application.port.out;

import com.elibrary.domain.model.Book;
import com.elibrary.domain.model.CatalogSearchCriteria;
import com.elibrary.domain.model.PageResult;

/**
 * Hexagonal search port decoupling catalog queries from the underlying search engine
 * (PostgreSQL pg_trgm in Stage 1, Elasticsearch/OpenSearch in Stage 2/3).
 */
public interface CatalogSearchPort {

    PageResult<Book> search(CatalogSearchCriteria criteria);
}
