package com.lunagcm.mitm.http.objects;

/**
 * Response object for query_cur_region requests.
 * Contains encrypted region data content and signature.
 */
public class QueryCurRegionRspJson {
    public String content;
    public String sign;

    public QueryCurRegionRspJson() {}

    public QueryCurRegionRspJson(String content, String sign) {
        this.content = content;
        this.sign = sign;
    }

    @Override
    public String toString() {
        return "QueryCurRegionRspJson{" +
                "content='" + content + '\'' +
                ", sign='" + sign + '\'' +
                '}';
    }
}