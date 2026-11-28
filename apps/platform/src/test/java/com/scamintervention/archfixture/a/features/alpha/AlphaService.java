package com.scamintervention.archfixture.a.features.alpha;

/** Violates 9a: reaches into another feature's schema. */
public class AlphaService {
    com.scamintervention.archfixture.a.features.beta.schema.BetaEntity entity;
}
