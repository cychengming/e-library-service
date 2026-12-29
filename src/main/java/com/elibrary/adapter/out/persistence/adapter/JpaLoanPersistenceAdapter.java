package com.elibrary.adapter.out.persistence.adapter;

import com.elibrary.adapter.out.persistence.entity.LoanEntity;
import com.elibrary.adapter.out.persistence.repository.SpringDataLoanRepository;
import com.elibrary.application.port.out.LoanRepositoryPort;
import com.elibrary.domain.model.Loan;
import com.elibrary.domain.model.LoanSortField;
import com.elibrary.domain.model.LoanStatus;
import com.elibrary.domain.model.LoanStatusFilter;
import com.elibrary.domain.model.PageResult;
import com.elibrary.domain.model.SortDirection;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
public class JpaLoanPersistenceAdapter implements LoanRepositoryPort {

    private static final RowMapper<Loan> LOAN_ROW_MAPPER = (rs, rowNum) -> new Loan(
            rs.getObject("id", UUID.class),
            rs.getObject("user_id", UUID.class),
            rs.getObject("book_id", UUID.class),
            LoanStatus.valueOf(rs.getString("status")),
            rs.getTimestamp("borrowed_at").toInstant(),
            rs.getTimestamp("due_at").toInstant(),
            toInstant(rs.getTimestamp("returned_at")),
            toInstant(rs.getTimestamp("expired_at"))
    );

    private final SpringDataLoanRepository repository;
    private final NamedParameterJdbcTemplate jdbcTemplate;

    public JpaLoanPersistenceAdapter(
            SpringDataLoanRepository repository,
            NamedParameterJdbcTemplate jdbcTemplate
    ) {
        this.repository = repository;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<Loan> findById(UUID loanId) {
        return repository.findById(loanId).map(this::toDomain);
    }

    @Override
    public Loan insert(Loan loan) {
        LoanEntity entity = new LoanEntity(
                loan.id(),
                loan.userId(),
                loan.bookId(),
                loan.status(),
                loan.borrowedAt(),
                loan.dueAt(),
                loan.returnedAt(),
                loan.expiredAt()
        );
        return toDomain(repository.saveAndFlush(entity));
    }

    @Override
    public long countUnexpiredActiveLoans(UUID userId, Instant now) {
        return repository.countUnexpiredActiveLoans(userId, now);
    }

    @Override
    public boolean existsUnexpiredActiveLoan(UUID userId, UUID bookId, Instant now) {
        return repository.existsUnexpiredActiveLoan(userId, bookId, now);
    }

    @Override
    public boolean markReturnedIfActive(UUID loanId, Instant returnedAt) {
        return repository.markReturnedIfActive(loanId, returnedAt) > 0;
    }

    @Override
    public boolean markExpiredIfActive(UUID loanId, Instant expiredAt) {
        return repository.markExpiredIfActive(loanId, expiredAt) > 0;
    }

    @Override
    public List<Loan> findExpiredActiveLoansForUserForUpdate(UUID userId, Instant now) {
        return repository.findExpiredActiveLoansForUserForUpdate(userId, now).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public List<Loan> findExpiredActiveLoansForBookForUpdate(UUID bookId, Instant now) {
        return repository.findExpiredActiveLoansForBookForUpdate(bookId, now).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public List<Loan> findExpiredActiveLoansBatchSkipLocked(Instant now, int batchSize) {
        return repository.findExpiredActiveLoansBatchSkipLocked(now, batchSize).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public PageResult<Loan> findByUser(
            UUID userId,
            LoanStatusFilter statusFilter,
            Instant now,
            int page,
            int size,
            LoanSortField sortField,
            SortDirection sortDirection
    ) {
        StringBuilder where = new StringBuilder(" WHERE user_id = :userId");
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("now", Timestamp.from(now))
                .addValue("limit", size)
                .addValue("offset", (long) page * size);

        switch (statusFilter) {
            case ACTIVE -> where.append(" AND status = 'ACTIVE' AND due_at > :now");
            case RETURNED -> where.append(" AND status = 'RETURNED'");
            case EXPIRED -> where.append(" AND (status = 'EXPIRED' OR (status = 'ACTIVE' AND due_at <= :now))");
            case ALL -> {
                // No status filter
            }
        }

        Long total = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM loans" + where, params, Long.class);
        long totalElements = total != null ? total : 0L;

        String orderCol = switch (sortField) {
            case BORROWED_AT -> "borrowed_at";
            case DUE_AT -> "due_at";
        };
        String dir = sortDirection == SortDirection.ASC ? "ASC" : "DESC";

        String selectSql = "SELECT id, user_id, book_id, status, borrowed_at, due_at, returned_at, expired_at " +
                "FROM loans" + where + " ORDER BY " + orderCol + " " + dir + ", id ASC LIMIT :limit OFFSET :offset";

        List<Loan> items = jdbcTemplate.query(selectSql, params, LOAN_ROW_MAPPER);
        int totalPages = totalElements == 0 ? 0 : (int) Math.ceil((double) totalElements / size);
        return new PageResult<>(
                items,
                page,
                size,
                totalElements,
                totalPages,
                page + 1 < totalPages,
                page > 0
        );
    }

    private Loan toDomain(LoanEntity entity) {
        return new Loan(
                entity.getId(),
                entity.getUserId(),
                entity.getBookId(),
                entity.getStatus(),
                entity.getBorrowedAt(),
                entity.getDueAt(),
                entity.getReturnedAt(),
                entity.getExpiredAt()
        );
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp != null ? timestamp.toInstant() : null;
    }
}
