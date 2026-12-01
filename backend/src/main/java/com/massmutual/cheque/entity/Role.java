package com.massmutual.cheque.entity;

/**
 * Role permissions per docs/architecture.md and docs/development-roadmap.md M1:
 * ADMIN manages users/settings and sees every module including audit logs;
 * OPERATOR uploads cheques and views processing results/history;
 * REVIEWER works manual review cases and views supporting fraud evidence.
 */
public enum Role {
    ADMIN,
    OPERATOR,
    REVIEWER,
}
