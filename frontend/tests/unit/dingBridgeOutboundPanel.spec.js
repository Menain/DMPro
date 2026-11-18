import Panel from '../../src/components/function/DingBridgeOutboundPanel.vue';

describe('DingTalk outbound reissue availability', () => {
  it('disables legacy null and failed outbound states when the release is withdrawn', () => {
    for (const outboundStatus of [null, 'NOT_STARTED', 'FAILED']) {
      expect(Panel.computed.reissueAllowed.call({ outboundStatus, disabled: true })).toBe(false);
      expect(Panel.computed.reissueAllowed.call({ outboundStatus, disabled: false })).toBe(true);
    }
  });

  it('keeps started and in-flight outbound attempts disabled', () => {
    for (const outboundStatus of ['STARTED', 'STARTING']) {
      expect(Panel.computed.reissueAllowed.call({ outboundStatus, disabled: false })).toBe(false);
    }
  });

  it('does not emit reissue for a disabled or in-flight action', () => {
    const emit = jest.fn();
    Panel.methods.handleReissue.call({ reissueAllowed: false, $emit: emit });
    Panel.methods.handleReissue.call({ reissueAllowed: true, reissuing: true, $emit: emit });
    expect(emit).not.toHaveBeenCalled();
    Panel.methods.handleReissue.call({ reissueAllowed: true, reissuing: false, $emit: emit });
    expect(emit).toHaveBeenCalledWith('reissue');
  });
});
