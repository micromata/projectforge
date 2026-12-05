import { describe, expect, it } from "vitest";
import {
  kostNumberOf,
  parseLanesAndPlanesConfig,
  splitCostObjectNames,
  splitEntries,
} from "./lanes-and-planes-config";

describe("splitEntries", () => {
  it("splits at commas, semicolons and line breaks", () => {
    expect(splitEntries("1.010.01.00;1.020.01.00, 5.*.09\n5.*.20\r\n")).toEqual(
      ["1.010.01.00", "1.020.01.00", "5.*.09", "5.*.20"]
    );
  });

  it("drops blanks and empty entries", () => {
    expect(splitEntries("  ;; ,\n  1.010.01.00  ,,")).toEqual(["1.010.01.00"]);
    expect(splitEntries("")).toEqual([]);
  });
});

describe("splitCostObjectNames", () => {
  it("splits at line breaks and before the next number only", () => {
    expect(
      splitCostObjectNames(
        "10050100 Travel, misc, 50123401 Project - Travel costs;50123402 B\n\n 50123403 C \r\n"
      )
    ).toEqual([
      "10050100 Travel, misc",
      "50123401 Project - Travel costs",
      "50123402 B",
      "50123403 C",
    ]);
  });
});

describe("kostNumberOf", () => {
  it("takes the formatted number of a display name", () => {
    expect(kostNumberOf("5.123.45.09: Diverses - Project - Customer")).toBe(
      "5.123.45.09"
    );
    expect(kostNumberOf("1.010.01.00")).toBe("1.010.01.00");
  });

  it("is null without a number", () => {
    expect(kostNumberOf("Diverses")).toBeNull();
  });
});

describe("parseLanesAndPlanesConfig", () => {
  it("completes the additional users and the missing settings", () => {
    const { config, invalid } = parseLanesAndPlanesConfig(
      '{"accountingInvoiceProfileIds":[1],"additionalUsers":[{"email":"a@example.org"}]}'
    );
    expect(invalid).toBe(false);
    expect(config.additionalUsers).toEqual([
      { email: "a@example.org", firstName: "", lastName: "" },
    ]);
    expect(config.generalKost1).toEqual([]);
    expect(config.existingCostObjects).toEqual([]);
    expect(config.userEmails).toEqual([]);
    expect(config.requireStaffNumber).toBe(false);
    expect(config.requireKost1).toBe(false);
    expect(config.requireCreditorAccount).toBe(false);
  });

  it("reads the Kost1 rule", () => {
    expect(
      parseLanesAndPlanesConfig('{"requireKost1":true}').config.requireKost1
    ).toBe(true);
    expect(
      parseLanesAndPlanesConfig('{"requireCreditorAccount":true}').config
        .requireCreditorAccount
    ).toBe(true);
  });

  it("reads the staff number rule", () => {
    expect(
      parseLanesAndPlanesConfig('{"requireStaffNumber":true}').config
        .requireStaffNumber
    ).toBe(true);
    expect(
      parseLanesAndPlanesConfig('{"requireStaffNumber":"yes"}').config
        .requireStaffNumber
    ).toBe(false);
  });

  it("completes the user emails and drops the removed settings", () => {
    const { config } = parseLanesAndPlanesConfig(
      '{"existingUserEmails":["a@example.org"],"confirmedEmailChanges":[],"userEmails":[{"userId":4},{"email":"b@example.org"}]}'
    );
    expect(config.userEmails).toEqual([
      { userId: 4, email: "" },
      { userId: null, email: "b@example.org" },
    ]);
    expect("existingUserEmails" in config).toBe(false);
    expect("confirmedEmailChanges" in config).toBe(false);
  });
});
