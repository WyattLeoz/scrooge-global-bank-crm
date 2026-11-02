# ADR 0004: Rules-based priority score instead of a conversion model

Status: Superseded, 2026-11-02. Priority scoring was removed with campaigns ([ADR 0006](0006-per-request-client-access.md)).

## Context

The v2 proposal planned a logistic-regression model trained on the UCI Bank Marketing dataset and served from a separate Python service. v2 itself named this the biggest schedule risk. The team chose a deterministic algorithm (C-6).

## Decision

`PriorityScorer` adds fixed, configurable points per factor (recent interest, prior conversion, product fit, responsiveness, engagement, fatigue, recent contact) to a base of 40. The result is clamped to 0–100, tiered HIGH/MEDIUM/LOW, and explained by its three largest contributions. It is never presented as a probability. Factors are `ScoringFactor` strategy classes. Each attempt snapshots the score and tier it had when made.

## Consequences

The score is deterministic, unit-testable and explainable by construction, with no second runtime. It is only as good as its weights, so its value is measured, not assumed: conversion rate by tier comes from logged attempts. Demo outcomes are generated from client attributes without the score (spec §13.6), so a weak tier split is a real finding, not a bug. A learned model can replace the scorer later behind the same interface.
