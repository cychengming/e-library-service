package com.elibrary.adapter.out.persistence.adapter;

import com.elibrary.application.port.out.CatalogSearchPort;
import com.elibrary.domain.model.Book;
import com.elibrary.domain.model.CatalogSearchCriteria;
import com.elibrary.domain.model.ContentType;
import com.elibrary.domain.model.PageResult;
import com.elibrary.domain.model.SortDirection;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Stage 1 PostgreSQL 16 search adapter using a pg_trgm GIN index on `search_text`
 * (`title + authors + isbn + issn`) and partial/composite B-tree indexes for filters.
 */
@Component
public class PostgresCatalogSearchAdapter implements CatalogSearchPort {

    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};

    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final RowMapper<Book> bookRowMapper;

    public PostgresCatalogSearchAdapter(NamedParameterJdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.bookRowMapper = (rs, rowNum) -> new Book(
                rs.getObject("id", UUID.class),
                rs.getString("title"),
                parseAuthors(rs.getString("authors")),
                ContentType.valueOf(rs.getString("content_type")),
                rs.getString("category"),
                rs.getString("publisher"),
                rs.getDate("published_date").toLocalDate(),
                rs.getString("description"),
                rs.getString("language"),
                (Integer) rs.getObject("page_count"),
                rs.getString("isbn"),
                rs.getString("issn"),
                rs.getString("issue_number"),
                rs.getInt("total_copies"),
                rs.getInt("available_copies"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    }

    @Override
    public PageResult<Book> search(CatalogSearchCriteria criteria) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("limit", criteria.size())
                .addValue("offset", (long) criteria.page() * criteria.size());

        if (criteria.query() != null && !criteria.query().isBlank()) {
            where.append(" AND search_text ILIKE :qPattern");
            params.addValue("qPattern", "%" + criteria.query().trim() + "%");
        }
        if (criteria.contentType() != null) {
            where.append(" AND content_type = :contentType");
            params.addValue("contentType", criteria.contentType().name());
        }
        if (criteria.category() != null && !criteria.category().isBlank()) {
            where.append(" AND LOWER(category) = LOWER(:category)");
            params.addValue("category", criteria.category().trim());
        }
        if (criteria.availableOnly()) {
            where.append(" AND available_copies > 0");
        }

        Long total = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM books" + where, params, Long.class);
        long totalElements = total != null ? total : 0L;

        String orderCol = switch (criteria.sortField()) {
            case TITLE -> "title";
            case PUBLISHED_DATE -> "published_date";
            case AVAILABLE_COPIES -> "available_copies";
            case CREATED_AT -> "created_at";
        };
        String dir = criteria.sortDirection() == SortDirection.ASC ? "ASC" : "DESC";

        String selectSql = "SELECT id, title, authors, content_type, category, publisher, published_date, " +
                "description, language, page_count, isbn, issn, issue_number, total_copies, available_copies, " +
                "created_at, updated_at FROM books" + where +
                " ORDER BY " + orderCol + " " + dir + ", id ASC LIMIT :limit OFFSET :offset";

        List<Book> items = jdbcTemplate.query(selectSql, params, bookRowMapper);
        int totalPages = totalElements == 0 ? 0 : (int) Math.ceil((double) totalElements / criteria.size());
        return new PageResult<>(
                items,
                criteria.page(),
                criteria.size(),
                totalElements,
                totalPages,
                criteria.page() + 1 < totalPages,
                criteria.page() > 0
        );
    }

    private List<String> parseAuthors(String json) {
        try {
            return objectMapper.readValue(json, STRING_LIST_TYPE);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize authors JSONB column", ex);
        }
    }
}
