package com.scamintervention.archfixture.ok.features.alpha;

@org.springframework.web.bind.annotation.RestController
@org.springframework.context.annotation.Profile("api")
public class AlphaController {
    AlphaService service;
}
