package com.langchain.central.service;

import com.google.inject.Singleton;
import lombok.extern.slf4j.Slf4j;

/**
 * @author ankush.nakaskar
 */
@Slf4j
@Singleton
public class LangChainService {

    public void process() {
        log.info("Service log in langchain service...!!!");
    }

}
