import { act, fireEvent, render, screen } from '@testing-library/react';
import { BrowserRouter, useLocation, useNavigate } from 'react-router-dom';
import { beforeEach, describe, expect, it } from 'vitest';
import useHistoryNavigation from '../useHistoryNavigation';

function Probe() {
  const { canGoBack, canGoForward, goBack, goForward } = useHistoryNavigation();
  const navigate = useNavigate();
  return (
    <>
      <output>{useLocation().pathname}</output>
      <button disabled={!canGoBack} onClick={goBack}>
        back
      </button>
      <button disabled={!canGoForward} onClick={goForward}>
        forward
      </button>
      <button onClick={() => navigate('/tasks')}>tasks</button>
      <button onClick={() => navigate('/inbox')}>inbox</button>
    </>
  );
}

const button = (name: string) => screen.getByRole('button', { name });
// jsdom walks its history on a timer.
const press = (name: string) =>
  act(async () => {
    fireEvent.click(button(name));
    await new Promise((resolve) => setTimeout(resolve, 20));
  });

describe('useHistoryNavigation', () => {
  beforeEach(() => window.history.replaceState(null, '', '/'));

  it('offers only the ways there is somewhere to go', async () => {
    render(
      <BrowserRouter>
        <Probe />
      </BrowserRouter>,
    );
    expect(button('back')).toBeDisabled();
    expect(button('forward')).toBeDisabled();

    await press('tasks');
    expect(button('back')).toBeEnabled();
    expect(button('forward')).toBeDisabled();

    await press('back');
    expect(screen.getByRole('status')).toHaveTextContent('/');
    expect(button('back')).toBeDisabled();
    expect(button('forward')).toBeEnabled();

    await press('forward');
    expect(screen.getByRole('status')).toHaveTextContent('/tasks');

    // Going somewhere new drops what was ahead.
    await press('back');
    await press('inbox');
    expect(button('forward')).toBeDisabled();
  });
});
