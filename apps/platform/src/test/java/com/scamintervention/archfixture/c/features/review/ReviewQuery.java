package com.scamintervention.archfixture.c.features.review;

/** Violates 9c: only the transfer feature may use TransferRepository. */
public class ReviewQuery {
    com.scamintervention.archfixture.c.features.transfer.schema.TransferRepository repository;
}
